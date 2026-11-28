package com.eventdrop.config;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.*;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.Arrays;
import java.util.Base64;

/**
 * AES-256/CBC/PKCS5Padding with an RSA-wrapped key.
 *
 * files_storage/keys/app_rsa.key -> RSA-2048 private key (PKCS8, base64)
 * files_storage/keys/app.key     -> AES-256 key wrapped with the RSA public key (base64)
 *
 * Ciphertext format: base64( IV[16] || AES-CBC(plaintext) )
 */
public final class AESUtils {
    private static final String ALGO = "AES/CBC/PKCS5Padding";
    private static final SecureRandom RANDOM = new SecureRandom();
    private static SecretKey secretKey;

    private AESUtils() {}

    public static synchronized void init(Path keysDir) throws Exception {
        Files.createDirectories(keysDir);
        Path rsaFile = keysDir.resolve("app_rsa.key");
        Path aesFile = keysDir.resolve("app.key");

        if (!Files.exists(rsaFile) || !Files.exists(aesFile)) {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();

            KeyGenerator kg = KeyGenerator.getInstance("AES");
            kg.init(256);
            SecretKey aes = kg.generateKey();

            Cipher wrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
            wrap.init(Cipher.WRAP_MODE, kp.getPublic());
            byte[] wrapped = wrap.wrap(aes);

            writeSecret(rsaFile, Base64.getEncoder().encodeToString(kp.getPrivate().getEncoded()));
            writeSecret(aesFile, Base64.getEncoder().encodeToString(wrapped));
        }

        byte[] pkcs8 = Base64.getDecoder().decode(Files.readString(rsaFile).trim());
        PrivateKey privateKey = KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(pkcs8));
        byte[] wrapped = Base64.getDecoder().decode(Files.readString(aesFile).trim());
        Cipher unwrap = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding");
        unwrap.init(Cipher.UNWRAP_MODE, privateKey);
        secretKey = (SecretKey) unwrap.unwrap(wrapped, "AES", Cipher.SECRET_KEY);
    }

    private static void writeSecret(Path file, String content) throws Exception {
        Files.writeString(file, content);
        try {
            Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
        } catch (UnsupportedOperationException ignored) {
            // non-POSIX file system (Windows)
        }
    }

    public static String encrypt(String plainText) {
        try {
            Cipher cipher = Cipher.getInstance(ALGO);
            byte[] iv = new byte[16];
            RANDOM.nextBytes(iv);
            cipher.init(Cipher.ENCRYPT_MODE, key(), new IvParameterSpec(iv));
            byte[] encrypted = cipher.doFinal(plainText.getBytes(StandardCharsets.UTF_8));
            byte[] combined = new byte[iv.length + encrypted.length];
            System.arraycopy(iv, 0, combined, 0, iv.length);
            System.arraycopy(encrypted, 0, combined, iv.length, encrypted.length);
            return Base64.getEncoder().encodeToString(combined);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Encryption failed", e);
        }
    }

    public static String decrypt(String cipherText) {
        try {
            byte[] combined = Base64.getDecoder().decode(cipherText.trim());
            byte[] iv = Arrays.copyOfRange(combined, 0, 16);
            byte[] encrypted = Arrays.copyOfRange(combined, 16, combined.length);
            Cipher cipher = Cipher.getInstance(ALGO);
            cipher.init(Cipher.DECRYPT_MODE, key(), new IvParameterSpec(iv));
            return new String(cipher.doFinal(encrypted), StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new IllegalStateException("Decryption failed - was conf.xml encrypted with a different key?", e);
        }
    }

    /** For tests only. */
    public static void initWithRawKey(byte[] raw) { secretKey = new SecretKeySpec(raw, "AES"); }

    private static SecretKey key() {
        if (secretKey == null) throw new IllegalStateException("AESUtils.init() has not been called");
        return secretKey;
    }
}
