package com.lemon.erp.modules.system.dto;

/**
 * 迁移一批本地文件的结果
 *
 * @param migrated        本批迁移的文件数
 * @param missing         本批跳过的文件数（本地文件已不存在，记录保持不变）
 * @param attachmentAfter 下一批从这个附件 ID 之后继续
 * @param imageAfter      下一批从这个图片 URL 之后继续
 * @param done            是否已全部处理
 */
public record StorageMigrateResult(int migrated, int missing, long attachmentAfter, String imageAfter, boolean done) {
}
