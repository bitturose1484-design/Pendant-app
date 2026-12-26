"""Optional independent JSON Schema check. Install jsonschema 4.x to run."""

import json
from pathlib import Path

from jsonschema import Draft202012Validator


def check() -> None:
    root = Path(__file__).resolve().parents[1] / "shared_protocol"
    schema = json.loads((root / "bridge.schema.json").read_text(encoding="utf-8"))
    vectors = json.loads((root / "vectors.json").read_text(encoding="utf-8"))
    Draft202012Validator.check_schema(schema)
    validator = Draft202012Validator(schema)
    for case in vectors["valid"]:
        validator.validate(case)
    for case in vectors["invalid"]:
        if validator.is_valid(case):
            raise ValueError(f"Invalid vector accepted: {case['id']}")
    print(f"Schema OK. {len(vectors['valid'])} accepted, {len(vectors['invalid'])} rejected.")


if __name__ == "__main__":
    check()
