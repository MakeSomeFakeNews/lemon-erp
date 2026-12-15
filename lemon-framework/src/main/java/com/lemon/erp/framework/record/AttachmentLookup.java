package com.lemon.erp.framework.record;

/**
 * 业务附件的查询（由系统模块实现），供业务模块按附件做校验，如报销提交时必须有票据附件
 */
public interface AttachmentLookup {

    /** 业务记录的附件个数，不校验访问权限 */
    long count(String bizType, long bizId);
}
