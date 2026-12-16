package com.lemon.erp.modules.system.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.i18n.Messages;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.file.FileStore;
import com.lemon.erp.framework.file.StoredFile;
import com.lemon.erp.framework.record.AttachmentLookup;
import com.lemon.erp.framework.record.RecordType;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.framework.setting.Setting;
import com.lemon.erp.framework.setting.SettingService;
import com.lemon.erp.modules.system.entity.SysAttachment;
import com.lemon.erp.modules.system.mapper.SysAttachmentMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 业务附件：上传、列表、下载、删除。权限 = 业务类型登记的功能权限 + 业务记录的数据权限；
 * 单据锁定附件后（{@link RecordType#lockAttachmentsWhen}）仍可追加，只能删除、修改本人上传的附件
 */
@Service
@RequiredArgsConstructor
public class SysAttachmentService implements AttachmentLookup {

    /** 每张单据的附件个数上限 */
    private static final int MAX_PER_BIZ = 50;
    /** 批量取附件每次最多的记录数 */
    private static final int MAX_BATCH = 500;
    /** 附件备注的最大长度 */
    private static final int MAX_REMARK = 255;

    private final SysAttachmentMapper attachmentMapper;
    private final FileStorageService fileStorageService;
    private final SysRecordAccessService recordAccessService;
    private final SettingService settings;

    public List<SysAttachment> list(String bizType, Long bizId) {
        Object record = recordAccessService.checkAttachment(bizType, bizId, false);
        boolean locked = recordAccessService.type(bizType).attachmentLocked(record);
        List<SysAttachment> list = attachmentMapper.selectByBiz(bizType, bizId);
        list.forEach(a -> a.setLocked(locked && !own(a)));
        return list;
    }

    @Override
    public long count(String bizType, long bizId) {
        return attachmentMapper.selectCount(Wrappers.<SysAttachment>lambdaQuery()
                .eq(SysAttachment::getBizType, bizType).eq(SysAttachment::getBizId, bizId));
    }

    /**
     * 列表批量取附件（如跟进记录的照片缩略图）：与自定义字段的批量取值相同，只校验业务类型的查看权限，
     * 返回附件信息不含文件内容；下载时仍按记录的数据权限校验
     */
    public Map<Long, List<SysAttachment>> batchList(String bizType, Collection<Long> bizIds) {
        RecordType type = recordAccessService.type(bizType);
        if (!recordAccessService.hasAny(type.attachmentView())) {
            throw new BizException("system.error.noPermissionView", Messages.get(type.name()), Messages.get("system.label.attachments"));
        }
        if (bizIds == null || bizIds.isEmpty()) {
            return Map.of();
        }
        if (bizIds.size() > MAX_BATCH) {
            throw new BizException("system.error.upRecordsTime", MAX_BATCH);
        }
        return attachmentMapper.selectByBizIds(bizType, bizIds).stream()
                .collect(Collectors.groupingBy(SysAttachment::getBizId, LinkedHashMap::new, Collectors.toList()));
    }

    @Transactional
    public SysAttachment upload(String bizType, Long bizId, MultipartFile file, String remark) {
        checkAccess(bizType, bizId, true);
        if (count(bizType, bizId) >= MAX_PER_BIZ) {
            throw new BizException("system.error.upAttachmentsPerDocument", MAX_PER_BIZ);
        }
        String name = file.getOriginalFilename();
        name = name == null || name.isBlank() ? "未命名" : Path.of(name.replace('\\', '/')).getFileName().toString(); // i18n-ignore 附件名称存库
        if (name.length() > 200) {
            name = name.substring(name.length() - 200);
        }
        // 单个附件上限见系统参数
        StoredFile stored = fileStorageService.storeAttachment(file, settings.getInt(Setting.ATTACHMENT_MAX_MB) * 1024L * 1024);
        // 事务回滚时删除已保存的文件
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_COMMITTED) {
                    fileStorageService.deleteAttachment(stored.storageId(), stored.path());
                }
            }
        });
        SysAttachment a = new SysAttachment();
        a.setBizType(bizType);
        a.setBizId(bizId);
        a.setFileName(name);
        a.setFileSize(file.getSize());
        a.setContentType(file.getContentType());
        a.setStorageId(stored.storageId());
        a.setStoragePath(stored.path());
        a.setRemark(normalizeRemark(remark));
        attachmentMapper.insert(a);
        a.setLocked(false);
        return a;
    }

    /**
     * 下载：校验权限后从附件所在的存储（上传时使用的本地磁盘或对象存储）读取，由后端转发给前端（对象存储不公开访问）。
     * 返回附件记录和文件流，调用方负责关闭
     */
    public Map.Entry<SysAttachment, FileStore.StoredObject> download(Long id) {
        SysAttachment a = get(id);
        checkAccess(a.getBizType(), a.getBizId(), false);
        try {
            return Map.entry(a, fileStorageService.openAttachment(a.getStorageId(), a.getStoragePath()));
        } catch (BizException e) {
            throw new BizException("system.error.attachmentFileDoesNotExist");
        }
    }

    @Transactional
    public void delete(Long id) {
        SysAttachment a = get(id);
        checkModify(a);
        attachmentMapper.deleteById(id);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                fileStorageService.deleteAttachment(a.getStorageId(), a.getStoragePath());
            }
        });
    }

    /** 修改附件备注（如证件有效期、合同签订日期），权限与上传、删除相同 */
    public void updateRemark(Long id, String remark) {
        SysAttachment a = get(id);
        checkModify(a);
        attachmentMapper.update(Wrappers.<SysAttachment>lambdaUpdate()
                .set(SysAttachment::getRemark, normalizeRemark(remark))
                .eq(SysAttachment::getId, id));
    }

    private static String normalizeRemark(String remark) {
        if (remark == null || remark.isBlank()) {
            return null;
        }
        String r = remark.trim();
        if (r.length() > MAX_REMARK) {
            throw new BizException("system.error.attachmentRemarkTooLong", MAX_REMARK);
        }
        return r;
    }

    private SysAttachment get(Long id) {
        SysAttachment a = attachmentMapper.selectById(id);
        if (a == null) {
            throw new BizException("system.error.attachmentDoesNotExist");
        }
        return a;
    }

    private void checkAccess(String bizType, Long bizId, boolean write) {
        recordAccessService.checkAttachment(bizType, bizId, write);
    }

    /** 删除、修改备注：需要上传权限；单据已锁定附件时只能处理本人上传的 */
    private void checkModify(SysAttachment a) {
        Object record = recordAccessService.checkAttachment(a.getBizType(), a.getBizId(), true);
        if (!own(a) && recordAccessService.type(a.getBizType()).attachmentLocked(record)) {
            throw new BizException("system.error.attachmentLocked", a.getFileName());
        }
    }

    private static boolean own(SysAttachment a) {
        return a.getCreateBy() != null && a.getCreateBy().equals(SecurityUtils.getUserId());
    }
}
