# Pendant relay API

The optional FastAPI service routes a small set of [SSDKM-BRIDGE](PROTOCOL.md) commands between two authenticated outbound connections. The gateway can be a simulated pendant today. A future phone gateway must require explicit local pairing before accepting a relay registration. Registration establishes ownership in this database only. It cannot verify physical possession of a wearable.

## First local run

Run commands from the repository root in PowerShell with Python 3.14. The example uses a persistent folder in your user profile. Restrict its permissions and treat both credential files like passwords. Use fresh credentials for deployment.

```powershell
python -m venv backend/.venv
$py = ".\backend\.venv\Scripts\python.exe"
& $py -m pip install -r backend/requirements-dev.txt
& $py -m pytest -q backend/tests
$private = Join-Path $env:LOCALAPPDATA "PendantRelay"
New-Item -Path $private -ItemType Directory -Force | Out-Null
$env:PENDANT_DATABASE_URL = "sqlite:///" + (Join-Path $private "relay.db").Replace("\", "/")
& $py -m backend.admin "$private/owner.secret"
$env:PENDANT_ALLOW_LOCAL_HTTP = "1"
& $py -m uvicorn backend.main:create_app --factory --host 127.0.0.1 --port 8000 --no-proxy-headers --no-access-log --log-level warning --ws websockets-sansio --ws-max-size 4096 --ws-max-queue 8 --ws-per-message-deflate false --ws-ping-interval 20 --ws-ping-timeout 20
```

Create an owner once. On future starts, skip the admin command and use the same database. The CLI refuses to overwrite an existing credential. Test by running the following in a second terminal.

```powershell
$private = Join-Path $env:LOCALAPPDATA "PendantRelay"
$headers = @{ Authorization = "Bearer " + (Get-Content "$private/owner.secret" -Raw).Trim() }
$base = "http://127.0.0.1:8000/v1/devices"
$device = Invoke-RestMethod -Method Post -Uri $base -Headers $headers
$device | ConvertTo-Json -Compress | Set-Content "$private/device.secret" -Encoding UTF8
& .\backend\.venv\Scripts\python.exe -m backend.sim_gateway ws://127.0.0.1:8000 "$private/device.secret"
```

Enroll once for each gateway. Reuse its device file on reconnect. To list devices or revoke a specific registration in another terminal, define the same `$private`, `$headers` and `$base` values first.

```powershell
Invoke-RestMethod -Method Get -Uri $base -Headers $headers
$id = (Get-Content "$private/device.secret" -Raw | ConvertFrom-Json).deviceId
# Revocation disconnects both endpoints and invalidates this ID permanently.
Invoke-RestMethod -Method Delete -Uri "$base/$id" -Headers $headers
```

For a full automated exchange run `python -m pytest backend/tests/test_loopback.py` using the virtual environment. It opens a temporary loopback port, creates an isolated owner and simulates both roles.

## HTTP contract

Use native clients. Send a single `Authorization: Bearer <token>` header. The service rejects browser origins and query strings. No route needs a request body.

| Method and route | Authentication | Result |
| --- | --- | --- |
| GET /health | None | 200 with `{"status":"ok"}` for process liveness |
| POST /v1/devices | Owner | 201 with server-generated `deviceId` and one-time `deviceToken` |
| GET /v1/devices | Owner | 200 with an array of the owner's `deviceId` and `online` pairs |
| DELETE /v1/devices/{id} | Owner | 204 on revocation, 404 for unknown or other owners' IDs |

401 indicates a missing or invalid owner credential. 403 indicates a transport or origin policy failure. 429 indicates throttling. The combined HTTP and WebSocket handshake budget is 60 requests per client IP in a 60-second window. Failed socket upgrades return a denial. `online` reflects an attached gateway and can lag network loss until a heartbeat timeout.

## WebSocket contract

1. The gateway connects to `wss://host/v1/devices/{id}/gateway` with its device token.
2. The owner connects to `wss://host/v1/devices/{id}/controller` with the owner token. Each role gets one connection per device. A controller needs a live gateway.
3. Send a single JSON text message up to 4,096 UTF-8 bytes per request. Supply the issued ID, a fresh message ID, the current Unix time in milliseconds and increasing sequence numbers starting at 1. For example, replace `DEVICE_ID` and the example timestamp in this request.

```json
{"v":"1.0","deviceId":"DEVICE_ID","id":"check1","type":"status.get","ts":1700000000000,"seq":1,"payload":{},"error":null,"ack":"request"}
```

4. Wait for the matching `status`, `pong` or `error` acknowledgement before sending another request. The server forwards only `ping`, `status.get`, `vibrate` and `controls.set`. It rejects unmuting, audio, arbitrary messages, unsolicited telemetry, device mismatches, stale sequences and reused IDs within a 256-ID window. The shared codec validates both directions. Each device role has a 120-frame budget per 60 seconds across reconnects.
5. Either disconnect ends the pair. Policy errors close with 1008, peer departure with 1001, and an unanswered request after 10 seconds with 1013. Reconnect the gateway first and start a fresh sequence. Query current state before retrying a command whose outcome is unknown. Never automatically replay a motor pulse. The sample gateway backs off from 1 to 30 seconds. WebSocket ping/pong monitors transport health independently of application commands.

## Self-hosting and boundaries

Set environment variables directly using [.env.example](.env.example) as a reference. The service does not read dotenv files. The SQLite default is `sqlite:///pendant.db`. Use a SQLAlchemy `postgresql+psycopg://` connection URL from a protected secret source for PostgreSQL, with certificate verification configured. The service creates missing tables on startup. Schema migration tooling is still pending.

Build from the repository root. The following assumes a server certificate and readable matching private key at `fullchain.pem` and `privkey.pem` in a local TLS folder. The process runs as UID 10001. Give that account read access to its key without granting public access.

```powershell
docker build -f backend/Dockerfile -t pendant-relay .
docker volume create pendant-data
docker run --rm -v pendant-data:/data --entrypoint python pendant-relay -m backend.admin /data/owner.secret
docker run --name pendant-relay -v pendant-data:/data -v "${PWD}/tls:/tls:ro" -p 8443:8443 pendant-relay
```

Copy the owner file once to protected operator storage using `docker cp pendant-relay:/data/owner.secret "$private/owner.secret"` from a second terminal with a private destination that does not already exist. Restrict access to the volume and its backups. For a native installation use the development server command with the loopback exception disabled, a suitable bind address, and `--ssl-certfile` and `--ssl-keyfile`. Keep exactly one worker. Use a trusted certificate and verify it on clients. Only the relay should accept incoming network traffic. Keep forwarding-header trust disabled for direct TLS. Avoid logging headers, queries, payloads and credential responses. See [OWASP WebSocket security guidance](https://cheatsheetseries.owasp.org/cheatsheets/WebSocket_Security_Cheat_Sheet.html).

The relay can see plaintext at TLS termination. The application database stores generated device IDs, ownership relationships and SHA-256 digests of random 32-byte bearer credentials. It stores no telemetry, commands or chat. The server requires TLS by default. The explicit development exception accepts only loopback clients and must stay off in deployment. Protect the offline admin tool and database. Owner credentials remain valid until the account is removed offline. Device revocation is live. Managed owner rotation, token expiry, distributed presence and rate limiting, phone enrollment and deployment testing are outstanding. No AI provider credentials are needed.
