package com.lemon.erp.modules.scm.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.lemon.erp.modules.scm.entity.ScmDocNoteLog;
import org.apache.ibatis.annotations.Param;

import java.util.List;

public interface ScmDocNoteLogMapper extends BaseMapper<ScmDocNoteLog> {

    /** 事项的处理记录，按时间先后 */
    List<ScmDocNoteLog> selectByNote(@Param("noteId") Long noteId);
}
