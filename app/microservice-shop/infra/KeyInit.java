import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.KeyFactory;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;

class KeyInit {
    public static void main(String[] args) throws Exception {
        Path privatePath = Path.of("/keys/private/private.der");
        var factory = KeyFactory.getInstance("RSA");
        RSAPrivateCrtKey key;
        if (Files.exists(privatePath)) {
            key = (RSAPrivateCrtKey) factory.generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(privatePath)));
        } else {
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            key = (RSAPrivateCrtKey) generator.generateKeyPair().getPrivate();
            write(privatePath, key.getEncoded(), "r--------", true);
        }
        var publicKey = factory.generatePublic(new RSAPublicKeySpec(key.getModulus(), key.getPublicExponent()));
        write(Path.of("/keys/public/public.der"), publicKey.getEncoded(), "r--r--r--", false);
    }

    static void write(Path path, byte[] data, String permissions, boolean privateKey) throws Exception {
        Path temporary = Files.createTempFile(path.getParent(), "key-", ".der");
        Files.write(temporary, data);
        Files.setPosixFilePermissions(temporary, PosixFilePermissions.fromString(permissions));
        if (privateKey) {
            Files.setAttribute(temporary, "unix:uid", 10001);
        }
        Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }
}
