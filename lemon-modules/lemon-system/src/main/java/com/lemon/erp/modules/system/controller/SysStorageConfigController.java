package com.lemon.erp.modules.system.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.system.dto.StorageMigrateRequest;
import com.lemon.erp.modules.system.dto.StorageMigrateResult;
import com.lemon.erp.modules.system.dto.StorageMigrateSummary;
import com.lemon.erp.modules.system.entity.SysStorageConfig;
import com.lemon.erp.modules.system.service.SysStorageConfigService;
import com.lemon.erp.modules.system.service.SysStorageMigrationService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 存储配置（平台专属，所有租户共用）：对象存储的配置、测试连通、设为当前使用、迁移本地文件
 */
@RestController
@RequestMapping("/system/storage")
@RequiredArgsConstructor
public class SysStorageConfigController {

    private final SysStorageConfigService configService;
    private final SysStorageMigrationService migrationService;

    @GetMapping
    @PreAuthorize("@ss.hasPerm('sys:storage:list')")
    public R<List<SysStorageConfig>> list() {
        return R.ok(configService.list());
    }

    @GetMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('sys:storage:list')")
    public R<SysStorageConfig> detail(@PathVariable Long id) {
        return R.ok(configService.detail(id));
    }

    @PostMapping
    @PreAuthorize("@ss.hasPerm('sys:storage:add')")
    @OperLog(title = "存储配置", type = OperType.INSERT) // i18n-ignore 操作日志存库
    public R<Long> create(@Validated @RequestBody SysStorageConfig config) {
        configService.create(config);
        return R.ok(config.getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize("@ss.hasPerm('sys:storage:edit')")
    @OperLog(title = "存储配置", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> update(@PathVariable Long id, @Validated @RequestBody SysStorageConfig config) {
        configService.update(id, config);
        return R.ok();
    }

    @DeleteMapping("/{ids}")
    @PreAuthorize("@ss.hasPerm('sys:storage:remove')")
    @OperLog(title = "存储配置", type = OperType.DELETE) // i18n-ignore 操作日志存库
    public R<Void> delete(@PathVariable List<Long> ids) {
        configService.delete(ids);
        return R.ok();
    }

    /** 测试连通：用表单中的配置上传、读回并删除一个小文件；修改时 SecretKey 为空则用已保存的（id 为配置 ID） */
    @PostMapping("/test")
    @PreAuthorize("@ss.hasAnyPerm('sys:storage:add', 'sys:storage:edit')")
    public R<Void> test(@RequestParam(required = false) Long id, @Validated @RequestBody SysStorageConfig config) {
        configService.test(id, config);
        return R.ok();
    }

    /** 设为当前使用：新上传的文件保存到这里（先测试连通） */
    @PutMapping("/{id}/current")
    @PreAuthorize("@ss.hasPerm('sys:storage:edit')")
    @OperLog(title = "存储配置-设为当前使用", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> setCurrent(@PathVariable Long id) {
        configService.setCurrent(id);
        return R.ok();
    }

    /** 改用本地磁盘 */
    @PutMapping("/local")
    @PreAuthorize("@ss.hasPerm('sys:storage:edit')")
    @OperLog(title = "存储配置-使用本地磁盘", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> useLocal() {
        configService.useLocal();
        return R.ok();
    }

    /** 本地磁盘中待迁移的附件、图片数 */
    @GetMapping("/migration")
    @PreAuthorize("@ss.hasPerm('sys:storage:migrate')")
    public R<StorageMigrateSummary> migrationSummary() {
        return R.ok(migrationService.summary());
    }

    /** 把一批本地文件迁移到当前使用的对象存储，页面按返回的位置循环调用直到完成 */
    @PostMapping("/migration")
    @PreAuthorize("@ss.hasPerm('sys:storage:migrate')")
    @OperLog(title = "存储配置-迁移本地文件", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<StorageMigrateResult> migrate(@RequestBody(required = false) StorageMigrateRequest request) {
        return R.ok(migrationService.migrate(request));
    }
}
