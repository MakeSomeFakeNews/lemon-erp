package com.lemon.erp.modules.scm.service;

import com.lemon.erp.modules.scm.model.DocNoteTarget;

import java.util.List;

/**
 * 登记可以追加备注、待处理事项的业务记录。供应链在 {@link ScmDocNoteTargets} 中登记本模块的单据和客户；
 * 依赖供应链的模块（生产、财务等）需要时实现本接口登记自己的单据，备注的存储、权限和事项处理由 {@link ScmDocNoteService} 统一实现
 */
public interface DocNoteTargetProvider {

    List<DocNoteTarget> targets();
}
