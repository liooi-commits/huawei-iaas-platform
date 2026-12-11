package com.biyelunwen.iaas.util;

import com.biyelunwen.iaas.common.BusinessException;
import com.biyelunwen.iaas.common.ErrorCode;
import org.springframework.util.StringUtils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.interfaces.RSAPublicKey;
import java.util.Base64;
import java.util.Map;

public final class SshKeyPairUtils {

    private static final Map<String, String> KEY_TYPE_TO_ALGORITHM = Map.of(
            "ssh-rsa", "RSA",
            "ssh-ed25519", "ED25519",
            "ecdsa-sha2-nistp256", "ECDSA",
            "ecdsa-sha2-nistp384", "ECDSA",
            "ecdsa-sha2-nistp521", "ECDSA"
    );

    private SshKeyPairUtils() {
    }

    public record GeneratedKeyPair(
            String publicKey,
            String privateKeyPem,
            String fingerprint,
            String algorithm
    ) {
    }

    public record ParsedPublicKey(
            String publicKey,
            String algorithm,
            String fingerprint
    ) {
    }

    public static GeneratedKeyPair generateRsa2048(String comment) {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("RSA");
            kpg.initialize(2048);
            KeyPair kp = kpg.generateKeyPair();

            RSAPublicKey rsaPublic = (RSAPublicKey) kp.getPublic();
            byte[] wireBlob = encodeRsaPublicBlob(rsaPublic);
            String b64Blob = Base64.getEncoder().encodeToString(wireBlob);
            String publicKey = StringUtils.hasText(comment)
                    ? "ssh-rsa " + b64Blob + " " + comment.trim()
                    : "ssh-rsa " + b64Blob;

            String fingerprint = computeSha256Fingerprint(wireBlob);

            String pkcs8Base64 = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                    .encodeToString(kp.getPrivate().getEncoded());
            String privateKeyPem = "-----BEGIN PRIVATE KEY-----\n"
                    + pkcs8Base64
                    + "\n-----END PRIVATE KEY-----\n";

            return new GeneratedKeyPair(publicKey, privateKeyPem, fingerprint, "RSA");
        } catch (NoSuchAlgorithmException | IOException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "生成 RSA SSH 密钥对失败: " + ex.getMessage());
        }
    }

    public static ParsedPublicKey parseAndValidatePublicKey(String rawPublicKey) {
        if (!StringUtils.hasText(rawPublicKey)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥内容不能为空");
        }
        String trimmed = rawPublicKey.trim();
        if (trimmed.contains("\n") || trimmed.contains("\r")) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "仅支持单行 OpenSSH 格式公钥");
        }
        String[] parts = trimmed.split("\\s+", 3);
        if (parts.length < 2) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥格式非法，需包含算法前缀与 Base64 密钥体");
        }
        String keyType = parts[0];
        String algorithm = KEY_TYPE_TO_ALGORITHM.get(keyType);
        if (algorithm == null) {
            throw new BusinessException(ErrorCode.BAD_REQUEST,
                    "不支持的 SSH 公钥类型: " + keyType + "，仅支持 ssh-rsa / ssh-ed25519 / ecdsa-sha2-nistp*");
        }

        byte[] blob;
        try {
            blob = Base64.getDecoder().decode(parts[1]);
        } catch (IllegalArgumentException ex) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥 Base64 编码格式非法");
        }

        if (blob.length < 16) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥数据长度非法");
        }
        int typeLen = ByteBuffer.wrap(blob, 0, 4).getInt();
        if (typeLen <= 0 || typeLen > 64 || 4 + typeLen > blob.length) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥二进制头格式非法");
        }
        String embeddedType = new String(blob, 4, typeLen, StandardCharsets.US_ASCII);
        if (!keyType.equals(embeddedType)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "SSH 公钥头部算法标识与密钥体不匹配");
        }

        String fingerprint = computeSha256Fingerprint(blob);
        String canonicalBlob = Base64.getEncoder().encodeToString(blob);
        String normalizedKey = parts.length >= 3 && StringUtils.hasText(parts[2])
                ? keyType + " " + canonicalBlob + " " + parts[2].trim()
                : keyType + " " + canonicalBlob;
        return new ParsedPublicKey(normalizedKey, algorithm, fingerprint);
    }

    public static String computeSha256Fingerprint(byte[] wireBlob) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(wireBlob);
            return "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException ex) {
            throw new BusinessException(ErrorCode.INTERNAL_ERROR, "无法初始化 SHA-256 摘要器");
        }
    }

    private static byte[] encodeRsaPublicBlob(RSAPublicKey publicKey) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeWireBytes(out, "ssh-rsa".getBytes(StandardCharsets.US_ASCII));
        writeMpint(out, publicKey.getPublicExponent());
        writeMpint(out, publicKey.getModulus());
        return out.toByteArray();
    }

    private static void writeMpint(ByteArrayOutputStream out, BigInteger value) throws IOException {
        if (BigInteger.ZERO.equals(value)) {
            writeWireBytes(out, new byte[0]);
            return;
        }
        writeWireBytes(out, value.toByteArray());
    }

    private static void writeWireBytes(ByteArrayOutputStream out, byte[] data) throws IOException {
        out.write(ByteBuffer.allocate(4).putInt(data.length).array());
        out.write(data);
    }
}
