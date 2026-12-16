package com.lemon.erp.framework.file;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.config.UploadProperties;
import com.lemon.erp.framework.config.WebMvcConfig;
import com.lemon.erp.framework.crypto.SecretCipher;
import com.lemon.erp.framework.tenant.TenantContext;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 文件存储：公开图片（头像、商品图片）和业务附件，保存到当前使用的存储（「存储配置」中设为当前使用的对象存储，没有时为本地磁盘），
 * 读取、删除、复制时按文件所在的存储处理，切换存储不影响已有文件。
 * <ul>
 *   <li>本地磁盘：图片存 {@code lemon.upload.path/{业务目录}/yyyy/MM/{uuid}.{ext}}，URL 为 /api/files/...；
 *       附件存 {@code lemon.upload.attachment-path/yyyy/MM/{uuid}.{ext}}，记录相对路径</li>
 *   <li>对象存储：图片键为 {@code [前缀/]public/{租户ID}/{业务目录}/yyyy/MM/{uuid}.{ext}}，URL 为 公开访问域名/键，没有公开域名时为
 *       /api/storage/{配置ID}/键（由后端转发，只能读取 public/ 下的文件）；附件键为 {@code [前缀/]private/{租户ID}/yyyy/MM/{uuid}.{ext}}，
 *       记录配置 ID 和完整的键，下载时由后端校验权限后转发</li>
 * </ul>
 */
@Slf4j
@Service
public class FileStorageService {

    public static final Set<String> IMAGE_EXTENSIONS = Set.of("png", "jpg", "jpeg", "gif", "webp");
    /** 对象存储中公开图片的转发地址（没有公开访问域名时） */
    public static final String STORAGE_URL_PREFIX = "/storage/";
    static final String PUBLIC_DIR = "public/";
    static final String PRIVATE_DIR = "private/";

    /** 附件禁止上传的扩展名（可执行文件、脚本） */
    private static final Set<String> BLOCKED_EXTENSIONS = Set.of("exe", "bat", "cmd", "com", "msi", "sh", "ps1", "vbs",
            "js", "jar", "dll", "scr", "html", "htm", "svg", "php", "jsp");
    private static final DateTimeFormatter MONTH_DIR = DateTimeFormatter.ofPattern("yyyy/MM");

    private final ObjectProvider<StorageConfigProvider> configProvider;
    private final FileStoreFactory storeFactory;
    private final SecretCipher secretCipher;
    private final LocalFileStore publicLocal;
    private final LocalFileStore attachmentLocal;
    /** 已创建的对象存储客户端：配置 ID → (连接参数指纹, 客户端)，参数变化时重建 */
    private final Map<Long, CachedStore> stores = new ConcurrentHashMap<>();

    @Value("${server.servlet.context-path:}")
    private String contextPath;

    private record CachedStore(String fingerprint, FileStore store) {
    }

    /** 文件所在位置：config 为 null 时为本地磁盘 */
    private record Location(StorageConfig config, FileStore store, String key) {
        Long storageId() {
            return config == null ? null : config.id();
        }
    }

    public FileStorageService(UploadProperties uploadProperties, ObjectProvider<StorageConfigProvider> configProvider,
                              FileStoreFactory storeFactory, SecretCipher secretCipher) {
        this.configProvider = configProvider;
        this.storeFactory = storeFactory;
        this.secretCipher = secretCipher;
        this.publicLocal = new LocalFileStore(uploadProperties.root());
        this.attachmentLocal = new LocalFileStore(uploadProperties.attachmentRoot());
    }

    // ---------------------------------------------------------------- 公开图片

    /**
     * 保存图片
     *
     * @param dir     业务目录，如 avatar
     * @param maxSize 最大字节数
     * @return 访问 URL，如 /api/files/avatar/2026/10/xxx.png；对象存储为 公开访问域名/键 或 /api/storage/{配置ID}/键
     */
    public String storeImage(MultipartFile file, String dir, long maxSize) {
        checkSize(file, maxSize);
        String ext = extension(file.getOriginalFilename());
        String contentType = file.getContentType();
        if (!IMAGE_EXTENSIONS.contains(ext) || contentType == null || !contentType.startsWith("image/")) {
            throw new BizException("framework.error.onlyImagesSupported", String.join("/", IMAGE_EXTENSIONS));
        }
        String relative = dir + "/" + randomName(ext);
        StorageConfig config = currentConfig();
        String key = config == null ? relative : publicKey(config, TenantContext.currentOrPlatform(), relative);
        try (InputStream in = file.getInputStream()) {
            put(config, publicStore(config), key, in, file.getSize(), contentType);
        } catch (IOException e) {
            throw saveFailed(e);
        }
        return imageUrl(config, key);
    }

    /**
     * 复制一张由 {@link #storeImage} 保存的图片到同一业务目录（如复制物料时复制商品图片），新文件保存到当前使用的存储，文件名随机
     *
     * @param url 原图片 URL
     * @return 新图片 URL；原文件不存在时返回 null
     */
    public String copyImage(String url, String dir) {
        Location source = locateImage(url);
        if (source == null) {
            return null;
        }
        String ext = extension(source.key());
        String relative = dir + "/" + randomName(ext);
        StorageConfig config = currentConfig();
        String key = config == null ? relative : publicKey(config, TenantContext.currentOrPlatform(), relative);
        try {
            if (Objects.equals(source.storageId(), config == null ? null : config.id())) {
                if (!source.store().exists(source.key())) {
                    return null;
                }
                source.store().copy(source.key(), key);
                markUsed(config);
            } else {
                try (FileStore.StoredObject obj = source.store().get(source.key())) {
                    if (obj == null) {
                        return null;
                    }
                    put(config, publicStore(config), key, obj.in(), obj.size(), imageContentType(ext));
                }
            }
        } catch (IOException e) {
            throw saveFailed(e);
        }
        return imageUrl(config, key);
    }

    /** 删除由 {@link #storeImage} 保存的图片（按 URL 判断所在存储），不是本服务保存的 URL 或删除失败时忽略 */
    public void deleteImage(String url) {
        Location location = locateImage(url);
        if (location == null) {
            return;
        }
        try {
            location.store().delete(location.key());
        } catch (IOException | RuntimeException e) {
            // 文件可能已被手工清理；对象存储暂时不可用时只留下孤立文件
            log.warn("Failed to delete image {}: {}", url, e.getMessage());
        }
    }

    /** 是否为本地磁盘中的公开图片（/api/files/...） */
    public boolean isLocalImage(String url) {
        return url != null && url.startsWith(localImagePrefix());
    }

    /**
     * 读取对象存储中的公开图片（没有公开访问域名时由后端转发）：只能读取配置的 public/ 下的文件
     *
     * @return 文件，配置不存在、键不合法或文件不存在时返回 null
     */
    public FileStore.StoredObject openPublic(Long storageId, String key) {
        StorageConfig config = config(storageId);
        if (config == null || !safeKey(key) || !key.startsWith(config.keyPrefix() + PUBLIC_DIR)) {
            return null;
        }
        try {
            return store(config).get(key);
        } catch (IOException e) {
            log.warn("Failed to read {} from storage {}: {}", key, storageId, e.getMessage());
            return null;
        }
    }

    /** 图片 URL 对应的存储和键；不是本服务保存的 URL 时返回 null */
    private Location locateImage(String url) {
        if (url == null || url.isEmpty()) {
            return null;
        }
        if (isLocalImage(url)) {
            String key = url.substring(localImagePrefix().length());
            return publicLocal.resolve(key) == null ? null : new Location(null, publicLocal, key);
        }
        String proxy = contextPath + STORAGE_URL_PREFIX;
        if (url.startsWith(proxy)) {
            String rest = url.substring(proxy.length());
            int slash = rest.indexOf('/');
            if (slash <= 0 || !rest.substring(0, slash).chars().allMatch(Character::isDigit)) {
                return null;
            }
            StorageConfig config = config(Long.valueOf(rest.substring(0, slash)));
            String key = rest.substring(slash + 1);
            return config == null || !safeKey(key) ? null : new Location(config, store(config), key);
        }
        for (StorageConfig config : configs()) {
            String base = publicBase(config);
            if (base != null && url.startsWith(base)) {
                String key = url.substring(base.length());
                return safeKey(key) ? new Location(config, store(config), key) : null;
            }
        }
        return null;
    }

    private String imageUrl(StorageConfig config, String key) {
        if (config == null) {
            return localImagePrefix() + key;
        }
        String base = publicBase(config);
        return base != null ? base + key : contextPath + STORAGE_URL_PREFIX + config.id() + "/" + key;
    }

    /** 本地公开图片 URL 的前缀（/api/files/） */
    public String localImagePrefix() {
        return contextPath + WebMvcConfig.FILE_URL_PREFIX;
    }

    /** 公开访问域名（以 / 结尾），没有时为 null */
    private static String publicBase(StorageConfig config) {
        String domain = config.publicDomain();
        if (domain == null || domain.isBlank()) {
            return null;
        }
        return domain.endsWith("/") ? domain : domain + "/";
    }

    // ---------------------------------------------------------------- 业务附件（不公开访问）

    /**
     * 保存业务附件到当前使用的存储（不公开访问）
     *
     * @return 所在存储和路径
     */
    public StoredFile storeAttachment(MultipartFile file, long maxSize) {
        checkSize(file, maxSize);
        String ext = extension(file.getOriginalFilename());
        if (BLOCKED_EXTENSIONS.contains(ext) || !ext.matches("[a-z0-9]{0,10}")) {
            throw new BizException("framework.error.fileTypeCannotUploaded");
        }
        String relative = randomName(ext);
        StorageConfig config = currentConfig();
        String key = config == null ? relative : privateKey(config, TenantContext.currentOrPlatform(), relative);
        try (InputStream in = file.getInputStream()) {
            put(config, attachmentStore(config), key, in, file.getSize(), file.getContentType());
        } catch (IOException e) {
            throw saveFailed(e);
        }
        return new StoredFile(config == null ? null : config.id(), key);
    }

    /**
     * 读取附件（调用方已校验权限），调用方负责关闭
     *
     * @param storageId 所在存储，本地磁盘为 null
     */
    public FileStore.StoredObject openAttachment(Long storageId, String path) {
        Location location = attachmentLocation(storageId, path);
        try {
            FileStore.StoredObject obj = location.store().get(location.key());
            if (obj == null) {
                throw new BizException("framework.error.storedFileNotFound");
            }
            return obj;
        } catch (IOException e) {
            throw new BizException("framework.error.failedReadFile", e.getMessage());
        }
    }

    /** 删除附件文件，失败忽略（记录已删除即可） */
    public void deleteAttachment(Long storageId, String path) {
        try {
            Location location = attachmentLocation(storageId, path);
            location.store().delete(location.key());
        } catch (IOException | RuntimeException e) {
            log.warn("Failed to delete attachment {} in storage {}: {}", path, storageId, e.getMessage());
        }
    }

    private Location attachmentLocation(Long storageId, String path) {
        if (storageId == null) {
            if (attachmentLocal.resolve(path) == null) {
                throw new BizException("framework.error.invalidFilePath");
            }
            return new Location(null, attachmentLocal, path);
        }
        StorageConfig config = config(storageId);
        if (config == null) {
            throw new BizException("framework.error.storageConfigNotFound", storageId);
        }
        if (!safeKey(path)) {
            throw new BizException("framework.error.invalidFilePath");
        }
        return new Location(config, store(config), path);
    }

    // ---------------------------------------------------------------- 存储配置：测试连通、迁移

    /** 当前使用的对象存储配置，使用本地磁盘时为 null */
    public StorageConfig currentConfig() {
        return configs().stream().filter(StorageConfig::current).findFirst().orElse(null);
    }

    /**
     * 测试连通：上传一个小文件，确认存在、读回内容一致后删除，失败时抛出带原因的业务异常
     *
     * @param secretKey 明文 SecretKey
     */
    public void test(StorageConfig config, String secretKey) {
        FileStore store = storeFactory.create(config, secretKey);
        String key = config.keyPrefix() + PRIVATE_DIR + "connectivity-test-" + UUID.randomUUID().toString().replace("-", "") + ".txt";
        byte[] content = ("lemon-erp storage test " + System.currentTimeMillis()).getBytes(StandardCharsets.UTF_8);
        try {
            store.put(key, new ByteArrayInputStream(content), content.length, "text/plain");
            boolean same;
            try (FileStore.StoredObject obj = store.get(key)) {
                same = obj != null && Arrays.equals(obj.in().readAllBytes(), content);
            }
            store.delete(key);
            if (!same) {
                throw new BizException("framework.error.storageTestReadMismatch");
            }
        } catch (IOException | RuntimeException e) {
            if (e instanceof BizException biz) {
                throw biz;
            }
            throw new BizException("framework.error.storageTestFailed", rootMessage(e));
        } finally {
            if (store instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception ignored) {
                    // 测试用的临时客户端
                }
            }
        }
    }

    /**
     * 把本地磁盘的公开图片复制到当前使用的对象存储（键为 [前缀/]public/{租户ID}/原相对路径），本地文件保留
     *
     * @return 新 URL；不是本地图片或本地文件不存在时返回 null
     */
    public String migrateImage(String url, Long tenantId) {
        StorageConfig config = requireCurrentConfig();
        if (!isLocalImage(url)) {
            return null;
        }
        String relative = url.substring(localImagePrefix().length());
        String key = publicKey(config, tenantId, relative);
        return copyFromLocal(publicLocal, relative, config, key) ? imageUrl(config, key) : null;
    }

    /**
     * 把本地磁盘的附件复制到当前使用的对象存储（键为 [前缀/]private/{租户ID}/原相对路径），本地文件保留
     *
     * @return 新位置；本地文件不存在时返回 null
     */
    public StoredFile migrateAttachment(String path, Long tenantId) {
        StorageConfig config = requireCurrentConfig();
        String key = privateKey(config, tenantId, path);
        return copyFromLocal(attachmentLocal, path, config, key) ? new StoredFile(config.id(), key) : null;
    }

    private StorageConfig requireCurrentConfig() {
        StorageConfig config = currentConfig();
        if (config == null) {
            throw new BizException("framework.error.storageMigrateNeedsObjectStorage");
        }
        return config;
    }

    private boolean copyFromLocal(LocalFileStore local, String relative, StorageConfig config, String key) {
        if (!safeKey(relative)) {
            return false;
        }
        try (FileStore.StoredObject obj = local.get(relative)) {
            if (obj == null) {
                return false;
            }
            put(config, store(config), key, obj.in(), obj.size(), imageContentType(extension(relative)));
            return true;
        } catch (IOException e) {
            throw saveFailed(e);
        }
    }

    // ---------------------------------------------------------------- 内部

    private void put(StorageConfig config, FileStore store, String key, InputStream in, long size, String contentType) throws IOException {
        store.put(key, in, size, contentType);
        markUsed(config);
    }

    private void markUsed(StorageConfig config) {
        if (config != null && !config.used()) {
            configProvider.ifAvailable(p -> p.markUsed(config.id()));
        }
    }

    private List<StorageConfig> configs() {
        StorageConfigProvider provider = configProvider.getIfAvailable();
        return provider == null ? List.of() : provider.configs();
    }

    private StorageConfig config(Long id) {
        return id == null ? null : configs().stream().filter(c -> id.equals(c.id())).findFirst().orElse(null);
    }

    private FileStore publicStore(StorageConfig config) {
        return config == null ? publicLocal : store(config);
    }

    private FileStore attachmentStore(StorageConfig config) {
        return config == null ? attachmentLocal : store(config);
    }

    /** 配置对应的客户端，连接参数变化时重建（旧客户端可能仍在使用，不主动关闭） */
    private FileStore store(StorageConfig config) {
        String fingerprint = config.fingerprint();
        CachedStore cached = stores.get(config.id());
        if (cached != null && cached.fingerprint().equals(fingerprint)) {
            return cached.store();
        }
        String secret = secretCipher.decrypt(config.secretKey());
        if (secret == null) {
            throw new BizException("framework.error.storageSecretInvalid", config.name());
        }
        FileStore store = storeFactory.create(config, secret);
        stores.put(config.id(), new CachedStore(fingerprint, store));
        return store;
    }

    @PreDestroy
    void close() {
        stores.values().forEach(c -> {
            if (c.store() instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception ignored) {
                    // 关闭应用时
                }
            }
        });
    }

    static String publicKey(StorageConfig config, Long tenantId, String relative) {
        return config.keyPrefix() + PUBLIC_DIR + tenantId + "/" + relative;
    }

    static String privateKey(StorageConfig config, Long tenantId, String relative) {
        return config.keyPrefix() + PRIVATE_DIR + tenantId + "/" + relative;
    }

    /** 对象键 / 相对路径：不能为空、不能有 .. 段、反斜杠、空段或以 / 开头 */
    static boolean safeKey(String key) {
        if (key == null || key.isEmpty() || key.startsWith("/") || key.contains("\\") || key.contains("//")) {
            return false;
        }
        return Arrays.stream(key.split("/")).noneMatch(s -> s.equals("..") || s.equals("."));
    }

    private static void checkSize(MultipartFile file, long maxSize) {
        if (file == null || file.isEmpty()) {
            throw new BizException("framework.error.selectFile");
        }
        if (file.getSize() > maxSize) {
            throw new BizException("framework.error.fileSizeCannotExceedMb", maxSize / 1024 / 1024);
        }
    }

    private static String extension(String name) {
        String ext = StringUtils.getFilenameExtension(name);
        return ext == null ? "" : ext.toLowerCase(Locale.ROOT);
    }

    private static String randomName(String ext) {
        return LocalDate.now().format(MONTH_DIR) + "/" + UUID.randomUUID().toString().replace("-", "") + (ext.isEmpty() ? "" : "." + ext);
    }

    /** 图片按扩展名给出类型（对象存储按它返回 Content-Type），其他文件为二进制流 */
    static String imageContentType(String ext) {
        return switch (ext) {
            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "webp" -> "image/webp";
            default -> "application/octet-stream";
        };
    }

    private static BizException saveFailed(IOException e) {
        return new BizException("framework.error.failedSaveFile", e.getMessage());
    }

    private static String rootMessage(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null && t.getCause() != t) {
            t = t.getCause();
        }
        String message = e.getMessage() != null ? e.getMessage() : t.getMessage();
        return message == null ? t.getClass().getSimpleName() : message;
    }
}
