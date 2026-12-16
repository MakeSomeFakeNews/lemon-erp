package com.lemon.erp.modules.system.controller;

import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.file.FileStore;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Locale;

/**
 * 对象存储中公开图片的转发（存储配置没有填写公开访问域名时，图片 URL 为 /api/storage/{配置ID}/{对象键}）：
 * 与 /api/files/** 一样不需要登录（文件名为随机 UUID，不能枚举），只能读取配置的 public/ 下的文件，附件不能经此访问
 */
@RestController
@RequiredArgsConstructor
public class StorageFileController {

    /** 文件名随机、内容不会变化，浏览器可长期缓存 */
    private static final CacheControl CACHE = CacheControl.maxAge(Duration.ofDays(30)).cachePublic();

    private final FileStorageService fileStorageService;

    @GetMapping(FileStorageService.STORAGE_URL_PREFIX + "{id}/**")
    public ResponseEntity<Resource> get(@PathVariable Long id, HttpServletRequest request) {
        String prefix = request.getContextPath() + FileStorageService.STORAGE_URL_PREFIX + id + "/";
        String uri = request.getRequestURI();
        FileStore.StoredObject obj = uri.startsWith(prefix) ? fileStorageService.openPublic(id, uri.substring(prefix.length())) : null;
        if (obj == null) {
            return ResponseEntity.notFound().build();
        }
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(contentType(uri))
                .cacheControl(CACHE)
                .header("X-Content-Type-Options", "nosniff");
        if (obj.size() >= 0) {
            builder.contentLength(obj.size());
        }
        return builder.body(new InputStreamResource(obj.in()));
    }

    /** 只对图片给出图片类型，其他按二进制流（不让浏览器当作页面打开） */
    private static MediaType contentType(String uri) {
        String ext = StringUtils.getFilenameExtension(uri);
        return switch (ext == null ? "" : ext.toLowerCase(Locale.ROOT)) {
            case "png" -> MediaType.IMAGE_PNG;
            case "jpg", "jpeg" -> MediaType.IMAGE_JPEG;
            case "gif" -> MediaType.IMAGE_GIF;
            case "webp" -> MediaType.parseMediaType("image/webp");
            default -> MediaType.APPLICATION_OCTET_STREAM;
        };
    }
}
