FROM python:3.14-slim
ENV PYTHONDONTWRITEBYTECODE=1 PYTHONUNBUFFERED=1 PENDANT_DATABASE_URL=sqlite:////data/pendant.db
WORKDIR /srv
COPY backend/requirements.txt ./requirements.txt
RUN python -m pip install --no-cache-dir -r requirements.txt && \
    useradd --system --uid 10001 --create-home pendant && \
    mkdir /data && chown pendant /data
COPY backend/*.py ./backend/
COPY shared_protocol/*.py ./shared_protocol/
COPY device_simulator/*.py ./device_simulator/
USER pendant
VOLUME ["/data"]
EXPOSE 8443
ENTRYPOINT ["python", "-m", "uvicorn", "backend.main:create_app", "--factory", "--host", "0.0.0.0", "--port", "8443", "--no-proxy-headers", "--no-access-log", "--ws", "websockets-sansio", "--ws-max-size", "4096", "--ws-max-queue", "8", "--ws-ping-interval", "20", "--ws-ping-timeout", "20", "--ws-per-message-deflate", "false", "--log-level", "warning"]
CMD ["--ssl-certfile", "/tls/fullchain.pem", "--ssl-keyfile", "/tls/privkey.pem"]
