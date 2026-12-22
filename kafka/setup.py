"""Generate the local, git-ignored Kafka PKI once. Never rotate existing secrets implicitly."""
from pathlib import Path
import os
import secrets
import subprocess
import tempfile

root = Path(__file__).resolve().parents[1]
dest = root / ".env.kafka"
if dest.exists():
    raise SystemExit("Existing .env.kafka directory: refusing to replace credentials.")


def secret():
    return secrets.token_hex(32)


def keytool(store, password, *args):
    subprocess.run(["keytool", "-keystore", str(store), "-storetype", "PKCS12",
                    "-storepass:env", "LOCAL_STORE_PASSWORD", *args],
                   env=dict(os.environ, LOCAL_STORE_PASSWORD=password), check=True)


with tempfile.TemporaryDirectory(dir=root, prefix=".env.kafka-") as tmp:
    base = Path(tmp)
    files = base / "files"
    broker = files / "broker"
    broker.mkdir(parents=True)
    ca = base / "ca.p12"
    ca_password = secret()
    public = base / "ca.crt"
    keytool(ca, ca_password, "-genkeypair", "-alias", "ca", "-dname", "CN=Inventory Local CA",
            "-keyalg", "RSA", "-keysize", "3072", "-validity", "1825",
            "-ext", "bc:c=ca:true", "-ext", "ku:c=keyCertSign,cRLSign")
    keytool(ca, ca_password, "-exportcert", "-alias", "ca", "-file", str(public))
    # This store contains only the public CA.
    keytool(broker / "trust.p12", "changeit", "-importcert", "-alias", "ca",
            "-noprompt", "-file", str(public))

    def issue(store, name, san, usage):
        password = secret()
        req, signed = base / "req", base / "signed"
        keytool(store, password, "-genkeypair", "-alias", name, "-dname", "CN=" + name,
                "-keyalg", "RSA", "-keysize", "2048")
        keytool(store, password, "-certreq", "-alias", name, "-file", str(req))
        keytool(ca, ca_password, "-gencert", "-alias", "ca", "-infile", str(req),
                "-outfile", str(signed), "-validity", "825", "-ext", "EKU=" + usage,
                "-ext", "SAN=" + san)
        for alias, cert in [("ca", public), (name, signed)]:
            keytool(store, password, "-importcert", "-noprompt", "-alias", alias, "-file", str(cert))
        return password

    local = "dns:localhost,ip:127.0.0.1"
    auth_pass = issue(files / "auth.p12", "auth", local + ",dns:host.docker.internal", "serverAuth")
    node_pass = issue(broker / "node.p12", "kafka", local + ",dns:kafka", "serverAuth,clientAuth")
    admin_pass = issue(broker / "admin.p12", "kafka-admin", "dns:kafka-admin", "clientAuth")
    producer, consumer, dlt = secret(), secret(), secret()
    aggregate = secret()
    (files / "auth.properties").write_text(f"""auth.kafka.enabled=true
auth.kafka.keystore={(dest / 'auth.p12').as_posix()}
auth.kafka.password={auth_pass}
auth.kafka.producer-secret={producer}
auth.kafka.consumer-secret={consumer}
auth.kafka.dlt-secret={dlt}
auth.kafka.aggregate-secret={aggregate}
""", encoding="utf-8")
    for service, credential in [("approval", producer), ("aggregation", consumer)]:
        (files / (service + ".properties")).write_text(f"""kafka.oauth.secret={credential}
kafka.truststore={(dest / 'broker/trust.p12').as_posix()}
""", encoding="utf-8")
    with (files / "aggregation.properties").open("a", encoding="utf-8") as output:
        output.write(f"kafka.dlt.secret={dlt}\n")
        output.write(f"kafka.aggregate.secret={aggregate}\n")
    (broker / "node.env").write_text(f"KAFKA_SSL_KEYSTORE_PASSWORD={node_pass}\nKAFKA_SSL_KEY_PASSWORD={node_pass}\n")
    (broker / "admin.properties").write_text(f"""security.protocol=SSL
ssl.truststore.type=PKCS12
ssl.truststore.location=/run/tls/trust.p12
ssl.truststore.password=changeit
ssl.keystore.type=PKCS12
ssl.keystore.location=/run/tls/admin.p12
ssl.keystore.password={admin_pass}
ssl.key.password={admin_pass}
""")
    files.rename(dest)
print("Created local credentials in .env.kafka")
