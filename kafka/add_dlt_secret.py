"""Upgrade an existing development PKI without changing either original Kafka login."""
from pathlib import Path
import secrets

directory = Path(__file__).resolve().parents[1] / ".env.kafka"
def provision(name):
    targets = {directory / "auth.properties": f"auth.kafka.{name}-secret",
               directory / "aggregation.properties": f"kafka.{name}.secret"}
    existing = {}
    for path, key in targets.items():
        for line in path.read_text(encoding="utf-8").splitlines():
            if line.startswith(key + "="):
                existing[path] = line.split("=", 1)[1]
    values = set(existing.values())
    if len(values) > 1 or any(len(value) < 32 for value in values):
        raise SystemExit(f"Inconsistent {name} credentials. No changes made.")
    credential = next(iter(values), secrets.token_hex(32))
    for path, key in targets.items():
        if path not in existing:
            with path.open("a", encoding="utf-8") as output:
                output.write(f"\n{key}={credential}\n")
    print(f"{name} credentials ready")


provision("dlt")
provision("aggregate")
