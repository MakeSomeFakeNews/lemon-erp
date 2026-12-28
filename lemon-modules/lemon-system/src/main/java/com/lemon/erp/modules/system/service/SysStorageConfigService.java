package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.cache.CacheService;
import com.lemon.erp.framework.crypto.SecretCipher;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.file.StorageConfig;
import com.lemon.erp.framework.file.StorageConfigProvider;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.modules.system.dto.StorageFileCount;
import com.lemon.erp.modules.system.entity.SysStorageConfig;
import com.lemon.erp.modules.system.mapper.SysAttachmentMapper;
import com.lemon.erp.modules.system.mapper.SysStorageConfigMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 「系统管理 → 存储配置」（平台专属，所有租户共用）：S3 兼容对象存储的配置，测试连通，设为当前使用（最多一个，没有时使用本地磁盘）。
 * <ul>
 *   <li>SecretKey 用 {@link SecretCipher} 加密保存，只写不读：列表、详情返回掩码，修改时为空表示不改</li>
 *   <li>保存过文件的配置（{@code used}）不能删除、不能修改路径前缀：已保存的附件记录、图片 URL 按配置 ID 和对象键找到文件；
 *       不再使用时切换到其他存储即可，旧文件仍可读取</li>
 *   <li>配置缓存在 {@code storage:configs}（{@link FileStorageService} 每次存取文件时读取），修改后在事务提交后清理</li>
 * </ul>
 */
@Service
@RequiredArgsConstructor
public class SysStorageConfigService implements StorageConfigProvider {

    public static final String CACHE_KEY = "storage:configs";
    private static final Duration CACHE_TTL = Duration.ofHours(12);
    private static final Pattern PATH_PREFIX = Pattern.compile("[A-Za-z0-9._-]+(/[A-Za-z0-9._-]+)*");
    private static final Pattern BUCKET = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]*");
    private static final Pattern REGION = Pattern.compile("[A-Za-z0-9_-]+");

    private final SysStorageConfigMapper configMapper;
    private final SysAttachmentMapper attachmentMapper;
    private final SecretCipher secretCipher;
    private final CacheService cache;
    /** FileStorageService 经 ObjectProvider 延迟取得本类（StorageConfigProvider），不构成循环依赖 */
    private final FileStorageService fileStorageService;
    private final TransactionTemplate transactionTemplate;
    private final TenantDataSources tenantDataSources;

    // ---------------------------------------------------------------- StorageConfigProvider

    @Override
    public List<StorageConfig> configs() {
        StorageConfig[] cached = cache.get(CACHE_KEY, StorageConfig[].class);
        if (cached != null) {
            return Arrays.asList(cached);
        }
        // 平台级配置，始终从平台库读取
        List<StorageConfig> list = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID,
                        () -> configMapper.selectList(Wrappers.<SysStorageConfig>lambdaQuery().orderByAsc(SysStorageConfig::getId)))
                .stream().map(SysStorageConfigService::toConfig).toList();
        cache.set(CACHE_KEY, list.toArray(StorageConfig[]::new), CACHE_TTL);
        return list;
    }

    @Override
    public void markUsed(Long id) {
        int n = TenantContext.callAs(TenantContext.PLATFORM_TENANT_ID, () -> configMapper.update(
                Wrappers.<SysStorageConfig>lambdaUpdate().set(SysStorageConfig::getUsed, true)
                        .eq(SysStorageConfig::getId, id).eq(SysStorageConfig::getUsed, false)));
        if (n > 0) {
            evict();
        }
    }

    private static StorageConfig toConfig(SysStorageConfig c) {
        return new StorageConfig(c.getId(), c.getName(), c.getEndpoint(), c.getRegion(), c.getBucket(), c.getAccessKey(), c.getSecretKey(),
                Boolean.TRUE.equals(c.getPathStyle()), c.getPublicDomain(), c.getPathPrefix(), Boolean.TRUE.equals(c.getIsDefault()),
                Boolean.TRUE.equals(c.getUsed()));
    }

    // ---------------------------------------------------------------- 页面

    /** 全部配置：SecretKey 为掩码，附带各配置中的附件数 */
    public List<SysStorageConfig> list() {
        Map<Long, Long> counts = tenantDataSources.queryEachDatabase(attachmentMapper::selectStorageCounts).stream()
                .flatMap(List::stream)
                .collect(Collectors.toMap(StorageFileCount::storageId, StorageFileCount::fileCount, Long::sum));
        List<SysStorageConfig> list = configMapper.selectList(Wrappers.<SysStorageConfig>lambdaQuery().orderByAsc(SysStorageConfig::getId));
        list.forEach(c -> {
            mask(c);
            c.setAttachmentCount(counts.getOrDefault(c.getId(), 0L));
        });
        return list;
    }

    public SysStorageConfig detail(Long id) {
        SysStorageConfig c = get(id);
        mask(c);
        return c;
    }

    public void create(SysStorageConfig input) {
        normalize(input);
        if (!StringUtils.hasText(input.getSecretKey())) {
            throw new BizException("system.error.storageSecretKeyRequired");
        }
        checkNameUnique(input.getName(), null);
        input.setId(null);
        input.setSecretKey(secretCipher.encrypt(input.getSecretKey()));
        input.setIsDefault(false);
        input.setUsed(false);
        configMapper.insert(input);
        evict();
    }

    /** 修改：SecretKey 为空时不改；保存过文件的不能修改路径前缀 */
    public void update(Long id, SysStorageConfig input) {
        SysStorageConfig old = get(id);
        normalize(input);
        checkNameUnique(input.getName(), id);
        if (Boolean.TRUE.equals(old.getUsed()) && !Objects.equals(old.getPathPrefix(), input.getPathPrefix())) {
            throw new BizException("system.error.storagePathPrefixLocked");
        }
        // 逐项写入（清空的可选项也要写入，updateById 会忽略 null）；SecretKey 为空时不改
        String secret = input.getSecretKey();
        configMapper.update(Wrappers.<SysStorageConfig>lambdaUpdate()
                .set(SysStorageConfig::getName, input.getName())
                .set(SysStorageConfig::getVendor, input.getVendor())
                .set(SysStorageConfig::getEndpoint, input.getEndpoint())
                .set(SysStorageConfig::getRegion, input.getRegion())
                .set(SysStorageConfig::getBucket, input.getBucket())
                .set(SysStorageConfig::getAccessKey, input.getAccessKey())
                .set(StringUtils.hasText(secret), SysStorageConfig::getSecretKey, secretCipher.encrypt(secret))
                .set(SysStorageConfig::getPathStyle, input.getPathStyle())
                .set(SysStorageConfig::getPublicDomain, input.getPublicDomain())
                .set(SysStorageConfig::getPathPrefix, input.getPathPrefix())
                .set(SysStorageConfig::getRemark, input.getRemark())
                .set(SysStorageConfig::getUpdateTime, LocalDateTime.now())
                .eq(SysStorageConfig::getId, id));
        evict();
    }

    /** 删除：当前使用的、保存过文件的不能删除 */
    @Transactional
    public void delete(List<Long> ids) {
        for (Long id : ids) {
            SysStorageConfig c = get(id);
            if (Boolean.TRUE.equals(c.getIsDefault())) {
                throw new BizException("system.error.storageCurrentCannotDelete", c.getName());
            }
            if (Boolean.TRUE.equals(c.getUsed())) {
                throw new BizException("system.error.storageUsedCannotDelete", c.getName());
            }
            configMapper.deleteById(id);
        }
        evict();
    }

    /** 设为当前使用（新文件保存到这里）：先测试连通（在事务之外），再切换 */
    public void setCurrent(Long id) {
        SysStorageConfig c = get(id);
        fileStorageService.test(toConfig(c), decryptSecret(c));
        transactionTemplate.executeWithoutResult(s -> {
            configMapper.update(Wrappers.<SysStorageConfig>lambdaUpdate().set(SysStorageConfig::getIsDefault, false)
                    .eq(SysStorageConfig::getIsDefault, true));
            configMapper.update(Wrappers.<SysStorageConfig>lambdaUpdate().set(SysStorageConfig::getIsDefault, true)
                    .eq(SysStorageConfig::getId, id));
            evict();
        });
    }

    /** 改用本地磁盘（不再有当前使用的对象存储），已保存在对象存储中的文件仍按所在配置读取 */
    public void useLocal() {
        configMapper.update(Wrappers.<SysStorageConfig>lambdaUpdate().set(SysStorageConfig::getIsDefault, false)
                .eq(SysStorageConfig::getIsDefault, true));
        evict();
    }

    /**
     * 测试连通：用页面上填写的配置（修改时 SecretKey 为空则用已保存的）上传一个小文件，读回后删除
     *
     * @param id 修改已有配置时为配置 ID，新建时为 null
     */
    public void test(Long id, SysStorageConfig input) {
        normalize(input);
        String secret = input.getSecretKey();
        if (!StringUtils.hasText(secret) && id != null) {
            secret = decryptSecret(get(id));
        }
        if (!StringUtils.hasText(secret)) {
            throw new BizException("system.error.storageSecretKeyRequired");
        }
        input.setId(id);
        input.setSecretKey(null);
        fileStorageService.test(toConfig(input), secret);
    }

    // ---------------------------------------------------------------- 内部

    private SysStorageConfig get(Long id) {
        SysStorageConfig c = id == null ? null : configMapper.selectById(id);
        if (c == null) {
            throw new BizException("system.error.storageConfigNotFound");
        }
        return c;
    }

    private String decryptSecret(SysStorageConfig c) {
        String secret = secretCipher.decrypt(c.getSecretKey());
        if (secret == null) {
            throw new BizException("framework.error.storageSecretInvalid", c.getName());
        }
        return secret;
    }

    private void checkNameUnique(String name, Long excludeId) {
        boolean exists = configMapper.exists(Wrappers.<SysStorageConfig>lambdaQuery().eq(SysStorageConfig::getName, name)
                .ne(excludeId != null, SysStorageConfig::getId, excludeId));
        if (exists) {
            throw new BizException("system.error.storageNameExists", name);
        }
    }

    /** 整理输入：去空格，服务地址补 https://，公开域名、路径前缀去掉首尾的 /，校验格式 */
    private static void normalize(SysStorageConfig c) {
        c.setName(trim(c.getName()));
        c.setEndpoint(url(c.getEndpoint(), "system.error.storageEndpointInvalid"));
        if (c.getEndpoint() == null) {
            throw new BizException("system.error.storageEndpointInvalid");
        }
        c.setPublicDomain(url(c.getPublicDomain(), "system.error.storagePublicDomainInvalid"));
        c.setRegion(trim(c.getRegion()));
        if (c.getRegion() != null && !REGION.matcher(c.getRegion()).matches()) {
            throw new BizException("system.error.storageRegionInvalid");
        }
        c.setBucket(trim(c.getBucket()));
        if (c.getBucket() == null || !BUCKET.matcher(c.getBucket()).matches()) {
            throw new BizException("system.error.storageBucketInvalid");
        }
        c.setAccessKey(trim(c.getAccessKey()));
        c.setSecretKey(trim(c.getSecretKey()));
        String prefix = trim(c.getPathPrefix());
        while (prefix != null && (prefix.startsWith("/") || prefix.endsWith("/"))) {
            prefix = trim(prefix.startsWith("/") ? prefix.substring(1) : prefix.substring(0, prefix.length() - 1));
        }
        if (prefix != null && (!PATH_PREFIX.matcher(prefix).matches() || Arrays.asList(prefix.split("/")).contains(".."))) {
            throw new BizException("system.error.storagePathPrefixInvalid");
        }
        c.setPathPrefix(prefix);
        c.setRemark(trim(c.getRemark()));
        if (c.getPathStyle() == null) {
            c.setPathStyle(false);
        }
    }

    /** http(s) 地址：没有协议时补 https://，去掉末尾的 /；不能带查询参数 */
    private static String url(String value, String errorKey) {
        String v = trim(value);
        if (v == null) {
            return null;
        }
        if (!v.contains("://")) {
            v = "https://" + v;
        }
        while (v.endsWith("/")) {
            v = v.substring(0, v.length() - 1);
        }
        try {
            URI uri = URI.create(v);
            String scheme = uri.getScheme();
            if (uri.getHost() == null || !("http".equals(scheme) || "https".equals(scheme)) || uri.getQuery() != null
                    || uri.getFragment() != null || uri.getUserInfo() != null) {
                throw new BizException(errorKey);
            }
        } catch (IllegalArgumentException e) {
            throw new BizException(errorKey);
        }
        return v;
    }

    /** 列表、详情不返回 SecretKey 明文：保留前 3 位和后 4 位，过短的全部隐藏 */
    private void mask(SysStorageConfig c) {
        String secret = secretCipher.decrypt(c.getSecretKey());
        c.setSecretKey(null);
        if (!StringUtils.hasText(secret)) {
            c.setSecretKeyMask(null);
        } else if (secret.length() <= 10) {
            c.setSecretKeyMask("******");
        } else {
            c.setSecretKeyMask(secret.substring(0, 3) + "****" + secret.substring(secret.length() - 4));
        }
    }

    private static String trim(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }

    /** 立即清理一次，有事务时提交后再清理一次（避免其他请求在提交前读到旧数据又写回缓存） */
    private void evict() {
        cache.delete(CACHE_KEY);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    cache.delete(CACHE_KEY);
                }
            });
        }
    }
}
