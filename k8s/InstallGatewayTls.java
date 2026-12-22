import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import java.util.Base64;
import java.util.Properties;

// Local Docker Desktop only. Run from the repository root with Java 21.
// Keep the private key out of files, logs, shell arguments and last-applied annotations.
class InstallGatewayTls {
    private static String encodePem(String type, byte[] data) {
        String body = Base64.getMimeEncoder(64, new byte[]{10}).encodeToString(data);
        String pem = "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n";
        return Base64.getEncoder().encodeToString(pem.getBytes(StandardCharsets.US_ASCII));
    }

    public static void main(String[] args) throws Exception {
        Path dir = Path.of(".env.kafka");
        Properties auth = new Properties();
        try (var input = Files.newInputStream(dir.resolve("auth.properties"))) {
            auth.load(input);
        }
        char[] password = auth.getProperty("auth.kafka.password").toCharArray();
        KeyStore store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(dir.resolve("auth.p12"))) {
            store.load(input, password);
        }
        var cert = (X509Certificate) store.getCertificate("auth");
        cert.checkValidity();
        var names = cert.getSubjectAlternativeNames();
        if (names == null || names.stream().noneMatch(name ->
                Integer.valueOf(2).equals(name.get(0)) && "host.docker.internal".equals(name.get(1)))) {
            throw new IllegalArgumentException("Missing host.docker.internal DNS SAN");
        }
        String secret = """
                {"apiVersion":"v1","kind":"Secret","type":"kubernetes.io/tls",
                 "metadata":{"name":"gateway-jwks-tls","namespace":"inventory"},
                 "data":{"tls.crt":"%s","tls.key":"%s"}}
                """.formatted(encodePem("CERTIFICATE", cert.getEncoded()),
                        encodePem("PRIVATE KEY", store.getKey("auth", password).getEncoded()));
        Process kubectl = new ProcessBuilder("kubectl", "--context", "docker-desktop",
                "-n", "inventory", "apply", "--server-side", "-f", "-")
                .redirectOutput(ProcessBuilder.Redirect.INHERIT)
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        try (var input = kubectl.getOutputStream()) {
            input.write(secret.getBytes(StandardCharsets.UTF_8));
        }
        System.exit(kubectl.waitFor());
    }
}
