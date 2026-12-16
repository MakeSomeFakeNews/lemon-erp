package com.lemon.erp.framework.crypto;

import com.lemon.erp.framework.config.JwtProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 平台配置中密钥（如「存储配置」的 SecretKey）的加密：AES-256-GCM（{@link AesGcmCipher}）。
 * 加密密钥取 {@code lemon.secret-key}（环境变量 {@code LEMON_SECRET_KEY}），没有配置时取登录令牌的签名密钥 {@code lemon.jwt.secret}；
 * 更换后已保存的密钥无法解密，需要在页面重新填写
 */
@Component
public class SecretCipher extends AesGcmCipher {

    public SecretCipher(@Value("${lemon.secret-key:}") String secretKey, JwtProperties jwt) {
        super(StringUtils.hasText(secretKey) ? secretKey : jwt.secret());
    }
}
