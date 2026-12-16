package com.lemon.erp.framework.file;

import java.util.List;

/**
 * 对象存储配置的来源，由系统模块实现（sys_storage_config，带缓存）；没有实现或没有配置时只使用本地磁盘
 */
public interface StorageConfigProvider {

    /** 全部配置（含不是当前使用的，旧文件仍按所在配置读取），SecretKey 为密文 */
    List<StorageConfig> configs();

    /** 标记配置已保存过文件（之后不能删除、不能修改路径前缀） */
    void markUsed(Long id);
}
