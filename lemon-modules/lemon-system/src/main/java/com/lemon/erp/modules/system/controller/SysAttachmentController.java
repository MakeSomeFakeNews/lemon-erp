package com.lemon.erp.modules.system.controller;

import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.log.OperLog;
import com.lemon.erp.framework.log.OperType;
import com.lemon.erp.modules.system.entity.SysAttachment;
import com.lemon.erp.modules.system.service.SysAttachmentService;
import lombok.RequiredArgsConstructor;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * 业务附件：权限按业务类型和业务记录在服务中校验
 */
@RestController
@RequestMapping("/system/attachment")
@RequiredArgsConstructor
public class SysAttachmentController {

    private final SysAttachmentService attachmentService;

    @GetMapping
    public R<List<SysAttachment>> list(@RequestParam String bizType, @RequestParam Long bizId) {
        return R.ok(attachmentService.list(bizType, bizId));
    }

    /** 多条记录的附件，按记录 ID 分组（列表显示缩略图），body 为记录 ID 列表 */
    @PostMapping("/batch")
    public R<Map<Long, List<SysAttachment>>> batch(@RequestParam String bizType, @RequestBody List<Long> bizIds) {
        return R.ok(attachmentService.batchList(bizType, bizIds));
    }

    @PostMapping
    @OperLog(title = "附件-上传", type = OperType.INSERT, saveParams = false) // i18n-ignore 操作日志存库
    public R<SysAttachment> upload(@RequestParam String bizType, @RequestParam Long bizId,
                                   @RequestParam("file") MultipartFile file,
                                   @RequestParam(required = false) String remark) {
        return R.ok(attachmentService.upload(bizType, bizId, file, remark));
    }

    /** 修改附件备注（如证件的有效期、合同的签订日期），权限与上传相同 */
    @PutMapping("/{id}/remark")
    @OperLog(title = "附件-修改备注", type = OperType.UPDATE) // i18n-ignore 操作日志存库
    public R<Void> remark(@PathVariable Long id, @RequestBody Map<String, String> body) {
        attachmentService.updateRemark(id, body.get("remark"));
        return R.ok();
    }

    /** 下载：以附件形式返回，禁止浏览器按内容猜测类型 */
    @GetMapping("/{id}/download")
    public ResponseEntity<Resource> download(@PathVariable Long id) {
        var entry = attachmentService.download(id);
        ResponseEntity.BodyBuilder builder = ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(entry.getKey().getFileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff");
        if (entry.getValue().size() >= 0) {
            builder.contentLength(entry.getValue().size());
        }
        // 输出完成后由消息转换器关闭文件流
        return builder.body(new InputStreamResource(entry.getValue().in()));
    }

    @DeleteMapping("/{id}")
    @OperLog(title = "附件-删除", type = OperType.DELETE) // i18n-ignore 操作日志存库
    public R<Void> delete(@PathVariable Long id) {
        attachmentService.delete(id);
        return R.ok();
    }
}
