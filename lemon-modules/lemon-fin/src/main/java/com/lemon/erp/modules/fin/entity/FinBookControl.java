package com.lemon.erp.modules.fin.entity;

import com.baomidou.mybatisplus.annotation.TableName;
import com.lemon.erp.common.base.BaseEntity;
import lombok.Data;
import lombok.EqualsAndHashCode;

/** 每个账套各一行结账顺序锁和成本截止版本，互不占用对方的锁 */
@Data
@EqualsAndHashCode(callSuper = true)
@TableName("fin_book_control")
public class FinBookControl extends BaseEntity {

    private String kind;
    private Long revision;
}
