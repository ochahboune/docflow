package io.docflow.app.gen.signing;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

@Service
public class SigningService {

    private final PrivateKey privateKey;
    private final PublicKey publicKey;

    public SigningService(@Value("${docflow.data-dir:./docflow-data}") String dataDir) throws Exception {
        Path dir = Path.of(dataDir);
        Files.createDirectories(dir);
        Path privPath = dir.resolve("signing.key");
        Path pubPath  = dir.resolve("signing.pub");

        if (Files.exists(privPath) && Files.exists(pubPath)) {
            KeyFactory kf = KeyFactory.getInstance("Ed25519");
            byte[] privBytes = Base64.getDecoder().decode(Files.readString(privPath).trim());
            byte[] pubBytes  = Base64.getDecoder().decode(Files.readString(pubPath).trim());
            this.privateKey = kf.generatePrivate(new PKCS8EncodedKeySpec(privBytes));
            this.publicKey  = kf.generatePublic(new X509EncodedKeySpec(pubBytes));
        } else {
            KeyPair kp = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
            this.privateKey = kp.getPrivate();
            this.publicKey  = kp.getPublic();
            Files.writeString(privPath, Base64.getEncoder().encodeToString(privateKey.getEncoded()));
            Files.writeString(pubPath,  Base64.getEncoder().encodeToString(publicKey.getEncoded()));
        }
    }

    public PrivateKey privateKey()    { return privateKey; }
    public PublicKey  publicKey()     { return publicKey; }
    public String     publicKeyBase64() {
        return Base64.getEncoder().encodeToString(publicKey.getEncoded());
    }
}
