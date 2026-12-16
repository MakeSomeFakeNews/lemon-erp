package com.lemon.erp.modules.ai.service;

import com.lemon.erp.framework.config.JwtProperties;
import com.lemon.erp.framework.crypto.AesGcmCipher;
import com.lemon.erp.modules.ai.AiProperties;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 「AI 设置」中 API Key 的加密存储：AES-256-GCM（{@link AesGcmCipher}），库中保存 {@code enc:} + Base64（12 字节 IV + 密文 + 认证标签）。
 * <p>
 * 加密密钥取 {@code lemon.ai.secret-key}（环境变量 {@code LEMON_AI_SECRET_KEY}），没有配置时取登录令牌的签名密钥
 * {@code lemon.jwt.secret}，经 SHA-256 得到 256 位密钥。更换密钥后已保存的 API Key 无法解密，视为未配置，需要在页面重新填写。
 * 升级前保存的明文 API Key 读取时仍可使用，由 {@link AiConfigService#find()} 改写为密文。
 */
@Slf4j
@Component
public class AiKeyCipher {

    private final AesGcmCipher cipher;

    public AiKeyCipher(AiProperties props, JwtProperties jwt) {
        String secret = StringUtils.hasText(props.getSecretKey()) ? props.getSecretKey() : jwt.secret();
        if (!StringUtils.hasText(secret)) {
            throw new IllegalStateException("lemon.ai.secret-key or lemon.jwt.secret is required to encrypt AI API keys");
        }
        this.cipher = new AesGcmCipher(secret);
    }

    /** 是否为本类加密后的值 */
    public boolean isEncrypted(String stored) {
        return cipher.isEncrypted(stored);
    }

    public String encrypt(String plain) {
        return cipher.encrypt(plain);
    }

    /**
     * 解密：不是密文（升级前的明文）时原样返回；密钥已更换等原因解密失败时返回 null（视为未配置）
     */
    public String decrypt(String stored) {
        String plain = cipher.decrypt(stored);
        if (plain == null && stored != null) {
            log.warn("AI API key cannot be decrypted (the encryption secret may have changed); please enter it again in AI settings");
        }
        return plain;
    }
}
