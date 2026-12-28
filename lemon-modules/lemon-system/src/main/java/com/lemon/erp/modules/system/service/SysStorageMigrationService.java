package com.lemon.erp.modules.system.service;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.file.ImageRef;
import com.lemon.erp.framework.file.ImageReferences;
import com.lemon.erp.framework.file.StorageConfig;
import com.lemon.erp.framework.file.StoredFile;
import com.lemon.erp.framework.tenant.TenantContext;
import com.lemon.erp.framework.tenant.database.TenantDataSources;
import com.lemon.erp.modules.system.dto.LocalAttachment;
import com.lemon.erp.modules.system.dto.StorageMigrateRequest;
import com.lemon.erp.modules.system.dto.StorageMigrateResult;
import com.lemon.erp.modules.system.dto.StorageMigrateSummary;
import com.lemon.erp.modules.system.mapper.SysAttachmentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 把本地磁盘中已有的文件迁移到当前使用的对象存储（「存储配置 → 迁移本地文件」，平台操作，处理所有租户）：
 * <ul>
 *   <li>附件：复制到 {@code [前缀/]private/{租户ID}/原相对路径}，改写 sys_attachment 的 storage_id、storage_path</li>
 *   <li>公开图片（头像、商品图片等，各模块实现 {@link ImageReferences}）：复制到 {@code [前缀/]public/{租户ID}/原相对路径}，
 *       改写所有引用它的 URL</li>
 * </ul>
 * 每次处理一批（页面循环调用直到完成），文件复制后逐条改写记录；本地文件不删除（确认无误后可手工清理），本地文件已不存在的跳过、记录不变。
 * 中途失败（如对象存储不可用）时已迁移的保持迁移后的状态，重新执行会继续处理剩余的文件
 */
@Service
@RequiredArgsConstructor
public class SysStorageMigrationService {

    /** 每批处理的文件数（每个文件一次上传），页面循环调用 */
    static final int BATCH = 50;

    private final FileStorageService fileStorageService;
    private final SysAttachmentMapper attachmentMapper;
    private final List<ImageReferences> imageReferences;
    private final TransactionTemplate transactionTemplate;
    private final TenantDataSources tenantDataSources;

    public StorageMigrateSummary summary() {
        StorageConfig current = fileStorageService.currentConfig();
        String prefix = fileStorageService.localImagePrefix();
        long attachments = tenantDataSources.queryEachDatabase(attachmentMapper::countLocal).stream().mapToLong(Long::longValue).sum();
        long images = tenantDataSources.queryEachDatabase(() -> countImages(prefix)).stream().mapToLong(Long::longValue).sum();
        return new StorageMigrateSummary(attachments, images, current == null ? null : current.name());
    }

    /** 迁移一批：逐个数据库（平台库、各租户的独立数据库），每个库先附件后图片，从请求中上一批的位置继续 */
    public StorageMigrateResult migrate(StorageMigrateRequest request) {
        if (fileStorageService.currentConfig() == null) {
            throw new BizException("framework.error.storageMigrateNeedsObjectStorage");
        }
        List<Long> scopes = tenantDataSources.scopes();
        Long scope = request == null || request.databaseTenantId() == null ? scopes.get(0) : request.databaseTenantId();
        if (!scopes.contains(scope)) {
            throw new BizException("system.error.tenantDoesNotExist");
        }
        StorageMigrateResult result = TenantContext.callAs(scope, () -> migrateBatch(scope, request));
        int next = scopes.indexOf(scope) + 1;
        return result.done() && next < scopes.size()
                ? new StorageMigrateResult(result.migrated(), result.missing(), scopes.get(next), 0, "", false) : result;
    }

    private StorageMigrateResult migrateBatch(Long scope, StorageMigrateRequest request) {
        long attachmentAfter = request == null || request.attachmentAfter() == null ? 0 : request.attachmentAfter();
        String imageAfter = request == null || request.imageAfter() == null ? "" : request.imageAfter();
        int migrated = 0;
        int missing = 0;
        List<LocalAttachment> attachments = attachmentMapper.selectLocal(attachmentAfter, BATCH);
        for (LocalAttachment a : attachments) {
            StoredFile moved = fileStorageService.migrateAttachment(a.storagePath(), a.tenantId());
            if (moved == null) {
                missing++;
            } else {
                attachmentMapper.updateStorage(a.id(), moved.storageId(), moved.path());
                migrated++;
            }
            attachmentAfter = a.id();
        }
        if (attachments.size() >= BATCH) {
            return new StorageMigrateResult(migrated, missing, scope, attachmentAfter, imageAfter, false);
        }
        int limit = BATCH - attachments.size();
        List<ImageRef> images = listImages(fileStorageService.localImagePrefix(), imageAfter, limit);
        for (ImageRef image : images) {
            String newUrl = fileStorageService.migrateImage(image.url(), image.tenantId());
            if (newUrl == null) {
                missing++;
            } else {
                transactionTemplate.executeWithoutResult(s -> imageReferences.forEach(r -> r.replaceUrl(image.url(), newUrl)));
                migrated++;
            }
            imageAfter = image.url();
        }
        return new StorageMigrateResult(migrated, missing, scope, attachmentAfter, imageAfter, images.size() < limit);
    }

    /** 各模块的图片 URL 合并去重、按 URL 排序后取前 limit 个 */
    private List<ImageRef> listImages(String prefix, String after, int limit) {
        if (limit <= 0) {
            return List.of();
        }
        Map<String, ImageRef> merged = new LinkedHashMap<>();
        imageReferences.stream().flatMap(r -> r.listByPrefix(prefix, after, limit).stream())
                .sorted(Comparator.comparing(ImageRef::url))
                .forEach(ref -> merged.merge(ref.url(), ref, (a, b) -> a.tenantId() <= b.tenantId() ? a : b));
        return merged.values().stream().limit(limit).toList();
    }

    /** 本地图片数（各模块分别去重后相加，同一 URL 被多个模块引用时会重复计算，只用于提示） */
    private long countImages(String prefix) {
        return imageReferences.stream().mapToLong(r -> r.countByPrefix(prefix)).sum();
    }
}
