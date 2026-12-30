# 数据库升级脚本

本目录下的 SQL 文件适用于 MySQL。PostgreSQL 请使用 [postgresql 子目录](postgresql/) 中的增量脚本，操作步骤见 [PostgreSQL 部署与维护](../../docs/postgresql.md)。

`sql/init.sql` 始终是最新版本的完整建表与初始数据脚本，**全新安装只执行 init.sql**，不需要执行这里的脚本。

已经在使用的数据库升级到新版本时，按下表**从上到下**执行上次部署后新增的脚本。同日脚本可能有依赖，不能按文件名字典序执行。所有脚本都可以重复执行，已经执行过的部分会自动跳过，不确定是否执行过时直接再执行一次即可。

| 脚本 | 说明 |
| --- | --- |
| `20261106_v1.0.0.sql` | 开源首版（2026-10-16）升级到 v1.0.0。这段时间内任一版本的代码部署的数据库都可以直接执行 |
| `20261108_order_discount.sql` | 整单优惠 / 抹零：销售 / 采购订单、销售报价单增加整单优惠金额（`whole_discount`）；订单明细增加已出入库金额、已退款金额、整单优惠分摊额（`done_amount`、`return_amount`、`discount_share`、`done_share`，分批出入库的尾差、订单变更重新分摊用，已出入库金额按历史出入库单回填），订单变更单增加变更前后的整单优惠；订单关闭时的尾差调整（`scm_order.close_adjust`、`scm_order_item.close_adjust` / `close_adjust_net`，应收应付来源字典增加 `ORDER_ADJUST`「订单尾差调整」） |
| `20261108_price_region.sql` | 客户区域改为业务字典 `scm_region`（客户、CRM 客户、线索的地区下拉选择，进销存报表按字典名称显示）：已有的区域文本与字典名称相同的换成键值，其余不同取值按租户写入字典后换成键值 |
| `20261108_settlement.sql` | 应收应付：收付款核销折让 / 抹零（`discount_amount`、`discount`，外币折让的原币 `discount_fc`）、多收转预收预付、外币预收预付（`fin_advance.currency` / `exchange_rate` / `amount_fc` / `used_fc`、`fin_advance_apply.amount_fc`，冲抵的单据一方本位币 `fin_advance_apply.bill_amount`（资产状况按截至日倒推应收应付用，历史数据回填））、冲账单（`fin_offset`，菜单「冲账单」、字典 `fin_offset_item`）、应付坏账按钮 |
| `20261108_stock_cost.sql` | 实时库存成本：物料移动加权平均成本（`wms_material_cost`）、库存流水的业务单价 / 成本单价 / 成本金额 / 往来单位、出入库明细的成本价，按历史单据和成本核算单价回填并标记为近似成本（`cost_estimated`），回填后物料库存金额与流水成本累计对齐（经营历史结余与库存查询金额一致）；盘点明细的盘盈成本价（`wms_check_item.cost_price`）；库存查询「查看成本金额」按钮（`wms:stock:cost`）；生产成本：完工入库的成本口径与料工费（`mes_wo_doc.cost_basis` / `material_cost` / `labor_cost` / `overhead_cost`，历史完工入库回填流水成本为材料）、完工后退料冲减产品成本（`mes_wo_doc.stock_cost_adjust`）、工单关闭转出成本（`mes_work_order.close_cost` / `close_stock_cost`） |
| `20261109_ecn_approver.sql` | 工程变更记录批准人（`mes_ecn.approve_by`），详情的「批准」显示批准人和时间；已批准的历史变更单没有批准人 |
| `20261109_gm_order_close.sql` | 总经理角色增加「采购订单关闭」「销售订单关闭」按钮权限（各租户按角色编码 gm），请购单的可见范围调整不需要改库 |
| `20261109_notice.sql` | 通知公告：新表 `sys_notice`、`sys_notice_target`（发布范围）、`sys_notice_recipient`（接收人与阅读记录）；字典公告状态 `sys_notice_status`、发布范围 `sys_notice_scope`（系统字典）、公告类型 `sys_notice_type`（业务字典，平台和已有租户各一份），站内消息类别增加「公告」（`NOTICE`）；菜单「系统管理 → 通知公告」（`sys:notice:*`），包含系统管理的套餐及其租户管理员加入，人事专员全部权限、普通用户只读（各租户按角色编码，非平台租户以套餐为上限） |
| `20261109_role_perms.sql` | 内置角色权限补齐（各租户按角色编码，非平台租户以套餐为上限）：质量工程师补齐员工自助、费用报销、借款申请；销售员增加服务工单处理、市场活动维护；新增菜单「项目 → 我的工时」（`pm:timesheet:mine`）并授权普通员工；新增内置角色「销售经理」（`sales_mgr`，本部门及以下，复制销售员权限并加客户分析、价目表和商品价格维护）；缩短总经理备注 |
| `20261109_system_bugs.sql` | 缺陷修复：在途调拨收货日期（`wms_stock_doc.receive_date`，历史单据取收货时间的日期）；工作中心所属车间（`mes_work_center.dept_id`，工单的数据权限部门取第一道工序工作中心的车间）；金额为 0 的应收应付单改为已核销（不生成凭证） |
| `20261110_arap_issue50.sql` | 应收应付的综合问题（issue #50）：收付款中冲抵预收预付（`fin_settlement.advance_offset`、`fin_settlement_item.advance_offset`，新表 `fin_settlement_advance` 登记收付款选用的预收预付，`fin_advance_apply.settlement_id` 关联在收付款中冲抵的记录）；收付款草稿（`fin_settlement.status` 增加 `DRAFT`，字典「审批状态」增加「草稿」，是否启用由业务参数「收付款先存草稿」控制，默认关闭）；按钮「收款单确认」「付款单确认」（`fin:receipt:confirm` / `fin:payment:confirm`），随套餐加入，已有收款单 / 付款单新增权限的角色同时授权。往来汇总、来源单据穿透联查不需要改库 |
| `20261110_ecn_flow.sql` | 工程变更审批的内置示例流程（`mes_ecn`，未发布）增加条件分支：变更原因为客户要求、质量问题或用料变更 ≥ 5 项时总经理审批（流程变量新增 `itemChanges` 用料变更项数、`opChanges` 工序变更项数）；只更新从未发布、从未修改过的模型，各租户按角色编码对应本租户的岗位角色。项目月结迟审批工时入账、合同已回款口径、分批预留合并不需要改库 |
| `20261110_mes_issue49.sql` | 生产制造（issue #49）：工单报工报废数量（`mes_work_order.scrap_qty`，按已有报工的各工序报废数回填），完工入库 + 报废达到工单数量时工单完工，在制产出按 工单数量 − 完工 − 报废 计算（已有完工入库且 完工 + 报废已达到数量的在制工单改为已完工，完工时间取最后一次完工入库或报工的时间）；工单计划完工日期索引；菜单「生产制造 → 生产统计」（人员计件统计、工序产量统计、工单完成情况、产品产量汇总、用料差异分析，`mes:stat:*`），包含生产工单的套餐及其租户管理员随套餐加入，内置角色按编码授权（平台以外的租户以套餐为上限）。业务参数「完工入库领料校验」（`mes.finish.kitCheck`，默认提示）不需要改库 |
| `20261110_other_income_rebate.sql` | 现金银行与返利：其他收支（新表 `fin_io_category` 收支类别、`fin_io_doc` / `fin_io_doc_item` 其他收入单与费用支出单；管理费用下增加业务招待费、水电费、租赁费、快递费明细科目；平台和已有租户各复制一份内置收支类别，科目按编码关联）；账户调拨的手续费承担方（`fin_fund_transfer.fee_bearer`，已有数据为转出账户）；返利协议的种类、计算方式和供应商（`scm_rebate.kind` / `calc_mode` / `supplier_id`，已有数据为销售返利、阶梯比例）、返利项目（新表 `scm_rebate_item`），应收应付来源「销售返利」改名为「返利」；字典收支方向、收支单状态、关联单位类型、手续费承担方、返利种类、返利计算方式，凭证来源增加「其他收支」；菜单「财务 → 资金与费用 → 其他收支」（`fin:io:*`）和「供应链 → 采购 → 采购返利」（`scm:purchaseRebate:*`），随套餐加入，内置角色按编码授权（平台以外的租户以套餐为上限） |
| `20261110_trade_discount_freight.sql` | 整单优惠不改变价格体系（issue #43）：出入库单记录本单分摊的整单优惠（`scm_trade_doc.discount_amount`），明细记录优惠前单价和分摊额（`scm_trade_doc_item.gross_price`、`discount_share`），按订单明细的分摊额回填已有单据，并按优惠前单价重算受影响的价格记忆；询价单的供应商整单优惠承诺（新表 `scm_inquiry_supplier`）；采购入库运费（`scm_trade_doc.freight`、`freight_bearer`、`carrier_supplier_id`、`freight_bill_id`，明细 `freight_share`，应收应付来源「采购运费」`PURCHASE_FREIGHT`）；发运单运费承担方（`scm_shipment.freight_bearer`，默认本公司承担，与原来一致；`freight_ar_bill_id` 代垫运费应收单）；系统字典「运费承担」`scm_freight_bearer`。销售毛利扣坏账、运费的口径（issue #38）只是查询，不需要改库 |
| `20261111_fund_transfer_fields.sql` | 账户调拨（issue #66）：经办人、票据号码（`fin_fund_transfer.handler_id`、`ticket_no`，可空）；手续费承担方改称「手续费支付账户」（`fee_bearer` 注释，系统字典 `fin_fee_bearer` 改名，取值名称改为「转出账户支付」「转入账户支付」，只改仍为原名称的）。手续费单独生成凭证分录（出纳日记账中作为支付账户的一笔支出）、收支汇总单列调拨手续费只是程序变化，已有调拨的凭证保持原样 |
| `20261111_print_formats.sql` | 打印模板多格式（issue #96）：同一单据可以有多份打印格式，`sys_print_template` 增加格式名称、是否默认、排序、状态（`name` / `is_default` / `sort` / `status`），唯一键改为 (`template_key`, `name`, `tenant_id`)，已有的模板成为各单据的默认格式「标准格式」；平台和已有租户的销售出库单预置示例格式「发货单（不含价格）」（标题「发货单」，隐藏单价、税率、金额，不作为默认），还没有修改过销售出库单模板的租户同时保存一份默认的标准格式（配置为空，与原默认版式一致）。只修改这一张表，与其他 20261111 脚本没有依赖 |
| `20261111_purchase_discount_freight.sql` | 采购入库的订单优惠、运费、承运商（issue #68）：引用订单的采购入库可修改本单订单优惠，记录与按订单分摊之差（`scm_trade_doc.discount_adjust`，已有单据为 0）；采购运费的入账方式（`scm_trade_doc.freight_cost`，已有带运费的入库单为计入存货成本 `INVENTORY`）；供应商的物流公司标识和营运路线（`scm_supplier.logistics` / `routes`），已被用作承运商（采购入库承运商、发运单运费结算供应商）的供应商标记为物流公司。业务参数「本公司承担的采购运费计入」（`scm.purchaseFreight.cost`，默认存货成本）、凭证科目「采购运费（计入当期费用时）」使用默认值，不需要改库 |
| `20261111_quick_lookup.sql` | 商品速查（issue #97）：菜单「供应链 → 销售 → 商品速查」（`scm:quickLookup:list`，Web 与小程序共用），包含「商品价格」页面的套餐随之加入，各租户的普通用户、总经理、采购员、销售员、仓库管理员、销售经理按角色编码授权（非平台租户以套餐为上限），已有商品价格页面的租户管理员同时授权。价格按已有权限过滤（进货类看采购订单 / 采购入库查看权限，库存均价看「查看成本金额」，售价类看报价 / 销售订单 / 销售出库查看权限），不新增按钮；用户选择显示的价格保存在个人设置 `quickLookup`（`sys_user_setting`）。只插入菜单和授权，与其他 20261111 脚本没有依赖 |
| `20261111_scm_partner_merge.sql` | 往来单位合并与关联（issue #95）：供应商的关联客户（`scm_supplier.customer_id`，一对一，唯一约束 `uk_supplier_customer`）、已合并标记（`scm_supplier.merged_to` / `scm_customer.merged_to`），已有数据为空；应收应付对冲（新表 `fin_netting` / `fin_netting_item`）；按钮「客户合并」「供应商合并」（`scm:customer:merge` / `scm:supplier:merge`）、「应收应付对冲」「删除对冲单」（`fin:netting:add` / `fin:netting:remove`），包含对应页面的套餐加入，有客户 / 供应商删除权限的角色（销售员除外）授权合并，有应收单删除权限的角色和能查看应收管理的会计授权对冲；系统字典「凭证来源」增加「应收应付对冲」`NETTING`。`customer_id` 加在 `routes`（由 `20261111_purchase_discount_freight.sql` 新增）之后，文件名排在它之后。升级后清空「用户权限」「字典数据」缓存 |
| `20261111_search_key.sql` | 下拉列表远程搜索与模糊检索（issue #86）：物料、客户、供应商增加检索列 `search_key`（`wms_material` / `scm_customer` / `scm_supplier`，编码、名称、规格、条码 / 联系人、电话去掉分隔符的小写串、数字串、拼音首字母）。拼音无法在 SQL 中计算，脚本只加列，已有数据由新版后端启动后自动回填（只处理为空的行、按主键分批、可重复执行；回填完成前仍可按编码、名称检索）。只给早已存在的三张表加列，与其他 20261111 脚本没有依赖 |
| `20261111_supplier_routes.sql` | 供应商营运路线加长（issue #81）：物流公司的营运路线（`scm_supplier.routes`）由 255 加长到 1000 个字符，可写完整的途经站点，已有数据不变；须在 `20261111_purchase_discount_freight.sql`（新增该列）之后执行 |
| `20261111_trade_draft.sql` | 进销存单据草稿与审核（issue #68）：新表 `scm_trade_draft` / `scm_trade_draft_item`（采购入库 / 退货、销售出库 / 退货的草稿，审核后生成出入库单并删除）；出入库单的审核人、审核时间（`scm_trade_doc.post_by`、`post_time`，已有单据取制单人、创建时间）；菜单「采购入库审核」等 4 个审核按钮（`scm:{purchaseIn,purchaseReturn,salesOut,salesReturn}:post`），包含对应页面的套餐加入，有新增按钮的角色和能查看页面的会计角色同时授权。是否启用由业务参数「进销存单据先存草稿」（`scm.tradeDoc.draft`，默认关闭）控制 |
| `20261111_trade_freight.sql` | 销售出库、销售退货、采购退货的运费（issue #72、#73）：出入库单和草稿的付给承运商方式、现付付款账户（`scm_trade_doc` / `scm_trade_draft` 的 `freight_settle`、`freight_account_id`），出入库单生成的往来单位代垫运费单据、费用支出单（`scm_trade_doc.freight_partner_bill_id`、`freight_io_id`），已有单据为空；其他收支单的来源单据（`fin_io_doc.source_type` / `source_id` / `source_no`，索引 `idx_io_doc_source`）；收支类别的内置标识（`fin_io_category.code`，唯一键 `uk_io_category_code`），平台和已有租户各增加内置类别「销售运费」「代垫运费」（科目取该租户凭证科目设置中的销售运费 / 代垫运费，没有设置按编码 6601 / 1221；已有同名支出类别时直接标记为内置）；应收应付单、供应商对账单明细的来源字段加长到 32（`fin_bill.source_type`、`fin_supplier_statement_line.source_type`）；系统字典「运费结算方式」`scm_freight_settle`，应收应付来源增加「销售运费」`SALES_FREIGHT`、「销售退货运费」`SALES_RETURN_FREIGHT`、「采购退货运费」`PURCHASE_RETURN_FREIGHT` |
| `20261111_trade_tax_rate.sql` | 税率（issue #82）：字典数据的扩展值（`sys_dict_data.ext_value`，业务模块为个别字典声明扩展值时使用）；业务字典「发票类型」`scm_invoice_kind`（开票类型，扩展值为税率：专票 13% / 9% / 6%、普票 13% / 3% / 1%、不开票 0%，平台和已有租户各一份，租户可自行增加）；采购 / 销售订单、销售报价单、出入库草稿的发票类型（`scm_order` / `scm_quotation` / `scm_trade_draft` 的 `invoice_kind`，已有单据为空）。修改了草稿表，文件名排在 `20261111_trade_draft.sql` 之后。业务参数「默认税率」（`scm.defaultTaxRate`，默认 13%，与原来一致）不需要改库 |
| `20261111_user_setting.sql` | 界面个性化：用户个人设置（新表 `sys_user_setting`，每个用户每项一行，内容为 JSON 对象，只能本人读写），保存界面设置（主题模式、主题色、布局、多标签页、紧凑模式等），换浏览器 / 设备登录后恢复；只新建一张表，与其他 20261111 脚本没有依赖 |
| `20261111_wms_material_category.sql` | 物料（商品）多级分类：新表 `wms_material_category`（每个租户一份，物料等仍按分类编码关联），物料表增加分类索引；各租户的业务字典 `wms_material_category` 迁为一级分类（编码 = 原键值、名称 = 原标签，排序、状态、内置标记沿用，已有物料和检验方案、促销、提成规则、凭证科目设置中的分类不变；物料上有、字典中已删除的编码补为一级分类，缺少的内置分类从平台补上），然后删除该业务字典（分类改在「物料管理」左侧的分类树中维护）；按钮「物料分类维护」（`wms:material:category`），包含物料管理的套餐加入，有物料修改权限的角色同时授权。升级后清空「字典数据」缓存（`dict:*`） |
| `20261111_wms_material_image.sql` | 物料资料（issue #94）：商品图片（新表 `wms_material_image`，排序最小的为主图；物料表增加主图 URL `wms_material.image_url`，已有物料为空）。图片文件存在公开文件目录 `lemon.upload.path/material/`（与头像相同，通过 `/api/files/**` 访问），部署时保证该目录持久化。复制物料、批次管理的启用 / 停用不需要改库。只给物料表加列并新建一张表，与其他 20261111 脚本没有依赖（排在 `20261111_wms_material_category.sql` 之后） |
| `20261112_stock_limit.sql` | 库存上下限与积压分析（issue #111）：物料增加库存上限（`wms_material.max_stock`）和库存预警方式（`alert_mode`，`TOTAL` 按总库存，默认，与原来的安全库存预警一致；`WAREHOUSE` 分仓库），新表 `wms_material_warehouse_limit`（物料 × 仓库的下限、上限）；原有的安全库存即库存下限，数据不变；系统字典「库存预警方式」`wms_stock_alert_mode`；菜单「积压分析」（供应链 → 进销存报表，`bi:jxc:overstock`，包含商品分析的套餐加入，内置角色普通用户、总经理、会计、采购员、仓库管理员授权，其他租户有商品分析的管理员也加入）。与其他脚本没有依赖。升级后清空「用户权限」「字典数据」缓存（`login:perms:*`、`dict:*`） |
| `20261112_transfer_price.sql` | 调拨的同价 / 差价调拨与调拨费用（issue #104）：调拨单表头增加调拨价格（`wms_stock_doc.transfer_pricing` / `price_level` / `price_factor`）、调出成本金额与调拨金额（`cost_amount`、`transfer_amount`）、调拨费用（`fee`、`fee_settle`、`fee_account_id`、`fee_carrier_id`、`fee_io_id`、`fee_bill_id`），明细增加调拨价、调拨金额（`wms_stock_doc_item.transfer_price`、`transfer_amount`）；已有调拨单按同价调拨回填（明细的调出成本价、调拨价 = 调出仓库流水的成本单价，表头金额为明细合计，调拨流水没有业务单价的记为成本单价）；平台和已有租户增加内置收支类别「调拨费用」`TRANSFER_FEE`（科目取凭证科目设置中的调拨费用，没有时按编码 6601；已有同名支出类别时直接标记为内置）；应收应付来源增加「调拨费用」`TRANSFER_FEE`。存货成本不变；与其他脚本没有依赖。升级后清空「字典数据」缓存（`dict:*`） |
| `20261115_check_dynamic.sql` | 动态盘点（issue #115）：盘点单「选择商品」按物料 + 仓库 + 发生时间查询库存流水（某段时间内有过变动的物料、最近变动时间），库存流水增加索引 `wms_stock_flow.idx_flow_material_wh`（`material_id, warehouse_id, create_time, biz_type`），流水多时加索引需要一些时间。没有数据变更，与其他脚本没有依赖 |
| `20261115_stock_analysis.sql` | 库存分析（issue #116）：菜单「周转分析」「滞销畅销」「库存预警」（供应链 → 进销存报表，菜单 385–387，`bi:jxc:turnover` / `bi:jxc:salesRate` / `bi:jxc:stockAlert`），包含积压分析的套餐加入，内置角色普通用户、总经理、会计、采购员、仓库管理员授权（与积压分析相同），其他租户有积压分析的管理员也加入。只增加菜单和授权，需要先执行 `20261112_stock_limit.sql`，与同日的 `20261115_check_dynamic.sql` 没有依赖。升级后清空「用户权限」缓存（`login:perms:*`） |
| `20261117_transfer_transit.sql` | 在途调拨的分批验收与差异处理（issue #124）：调拨单增加预计到达日期、原调拨单（`wms_stock_doc.expected_date`、`origin_id`，索引 `idx_stock_doc_origin`），状态增加部分到货 `PARTIAL`、验收异常 `EXCEPTION`；明细增加在途进度（`wms_stock_doc_item.received_qty` / `diff_qty` / `returned_qty` / `lost_qty`）；库存流水增加业务日期 `wms_stock_flow.biz_date`（报表的调入流水日期改为按它统计）；新表调拨验收单 `wms_transfer_receipt` / `wms_transfer_receipt_item`、差异 `wms_transfer_diff`。已有数据：已完成的在途调拨视为全部验收（明细已验收 = 数量，补一张验收单 DR + 调拨单号，调入流水的业务日期回填为原收货日期），在途未收货的按新流程继续（剩余全部为未到量）。字典：单据状态增加「部分到货」「验收异常」，新增系统字典 `wms_transfer_diff_type`、`wms_transfer_resolution`；按钮「调拨收货」改名「调拨验收入库」，新增「调拨差异处理」（1326，`wms:transfer:resolve`），包含调拨单页面的套餐加入，有调拨验收入库权限的角色同时授权。与其他脚本没有依赖。升级后清空「用户权限」「字典数据」缓存（`login:perms:*`、`dict:*`） |
| `20261118_cash_account.sql` | 资金账户（issue #136）：新表 `fin_cash_account`（资金账户：名称、类型、入账科目、开户行、账号、启用日期、日记账期初、对账单期初、状态，一个入账科目对应一个账户）、`fin_bank_opening_item`（银行类账户的期初未达账）；各租户没有 1012 时补充会计科目「其他货币资金」，1012 还没有下级和分录时补充下级「微信」101201、「支付宝」101202；回填资金账户：各租户「指定科目」（凭证科目设置的库存现金、银行存款、其他货币资金，未设置时为 1001、1002、1012）下的每个末级科目建一个账户（名称取科目名称，重名的加编码；状态同科目；启用日期为空，日记账期初仍取科目期初余额），原有单据、凭证不变；系统字典「资金账户类型」`fin_cash_account_type`、「期初未达账类型」`fin_bank_opening_side`；菜单「资金账户」（财务 → 资金与费用，`fin:cashAccount:list/add/edit/remove`，包含出纳管理的套餐加入，内置角色出纳、会计可维护，总经理、普通用户只读，其他租户有出纳管理的管理员也加入）。与其他脚本没有依赖。升级后清空「用户权限」「字典数据」缓存（`login:perms:*`、`dict:*`） |
| `20261118_customer_statement.sql` | 客户对账单（issue #134）：新表 `fin_customer_statement` / `fin_customer_statement_line`（按客户 + 期间生成的往来对账快照：期初、本期应收、收款、折让、对冲、期末和逐笔明细，发送后客户在经销商门户确认或提出异议，单号规则 `KDZ`）；菜单「客户对账」（应收应付，425，`fin:customerStatement:list`，按钮 4250–4252 `add` / `edit` / `remove`，排在供应商对账之后，往来对账单、冲账单顺延）、经销商门户「对账单」（426，`dealer:statement:list`，按钮 4260 `dealer:statement:confirm`）；包含供应商对账（299）的套餐加入客户对账，包含「我要订货」（320）的套餐加入门户对账单；内置角色普通用户、总经理、出纳查看，会计全部，经销商角色查看和确认，其他租户的管理员按套餐加入；字典 `fin_statement_status` 的说明改为「供应商 / 客户对账单的状态」。与其他脚本没有依赖。升级后清空「用户权限」缓存（`login:perms:*`） |
| `20261206_company_info.sql` | 企业信息与纳税人类型、会计制度（issue #146）：新表 `sys_company`（每个租户一行：企业名称、纳税人识别号、法定代表人、注册地址、电话、开户行、银行账号、纳税人类型、会计制度），平台和已有租户各建一行（一般纳税人、企业会计准则，与原来一致），企业名称取原打印模板「通用设置」中填写的公司名称（没有为空，打印仍取租户名称 / 系统名称），迁移后删除打印模板的通用设置（`_common`）；出入库单「进项税额计入成本」（`scm_trade_doc.tax_in_cost`）、应收应付单「生成时为小规模纳税人」（`fin_bill.small_scale`），已有单据为 0；各租户在应交税费下增加科目 222108「应交增值税（小规模纳税人）」；菜单「系统管理 → 企业信息」（`sys:company:list` / `sys:company:edit`），包含业务参数的套餐加入，普通用户只读，其他租户有业务参数的管理员加入。与其他脚本没有依赖。升级后清空「用户权限」缓存（`login:perms:*`） |
| `20261206_data_reset.sql` | 账套初始化（issue #144）：菜单「账套初始化」（系统管理，429，`sys:dataReset:list`，按钮 4290「执行初始化」`sys:dataReset:execute`），包含用户管理（100）的套餐加入，其他租户有用户管理的管理员也加入；超级管理员拥有全部菜单，不授给其他内置角色。只增加菜单和授权，没有表结构变化，与其他脚本没有依赖。升级后清空「用户权限」缓存（`login:perms:*`） |
| `20261209_package_category.sql` | 物料分类「包装物」（issue #153）：各租户（含平台）在周转材料 1411 下增加明细科目 141101「包装物」、141102「低值易耗品」，只在 1411 还没有下级且没有被使用（凭证分录、科目期初、凭证科目设置、预算及各业务单据）时拆分，已使用的保持原样（预置存货科目取不到明细科目时沿用 1411，与原来一致）；各租户增加内置一级物料分类「包装物」（`PACKAGE`，存货科目预置为周转材料-包装物），已有该编码或同名一级分类的跳过。「包装材料」（`PACKING`）仍按原材料核算。与其他脚本没有依赖。升级后清空「字典数据」缓存（`dict:*`） |
| `20261215_customer_master.sql` | 统一客户基础档案（issue #158）：客户资料增加网站（`scm_customer.website`）；CRM 客户的地区、网站合并回客户资料（客户资料为空时取 CRM 的值，两边都有且不同时以客户资料为准）后删除 `crm_customer.region` / `website`；客户资料的联系人与 CRM 首要联系人对齐（客户资料没有联系人的取首要联系人；有联系人的，同名联系人设为首要，没有同名的新建首要联系人，原首要联系人保留为普通联系人；客户资料有电话的以它为准，没有的取同名联系人的电话）。与其他脚本没有依赖 |
| `20261215_doc_note.sql` | 单据备注、待处理事项与员工附件权限（issue #160）：附件备注列 `sys_attachment.remark`；新表 `scm_doc_note`（单据备注与待处理事项）、`scm_doc_note_log`（事项处理记录）；员工档案下按钮「员工附件查看」（2004，`hr:employee:attachment`）、「员工附件管理」（2005，`hr:employee:attachmentEdit`），包含员工档案的套餐加入，人事专员和其他租户有员工档案的管理员加入（其他角色不再能查看员工附件，需要时在角色管理中勾选）；菜单「供应链 → 往来单位 → 待处理事项」（438，`scm:docIssue:list`，按钮 4380「追加备注」`scm:docNote:add`、4381「处理事项」`scm:docIssue:handle`），包含客户或供应商页面的套餐加入，有其中之一的角色加入菜单，采购员、销售员、仓库管理员、销售经理和其他租户的管理员加入按钮；字典「事项类型」`scm_doc_issue_type`（业务字典，平台和各租户各一份，暂缓发货为内置）、「事项状态」`scm_doc_issue_status`、「事项处理动作」`scm_doc_issue_action`。与其他脚本没有依赖。升级后清空「用户权限」「字典数据」缓存（`login:perms:*`、`dict:*`） |
| `20261215_hr_scheduled_change.sql` | 人事异动预约生效（issue #159）：转正、调岗、离职的生效日期在今天之后时记为待生效（`hr_employee_change.status` 增加 `PENDING`，新增索引 `idx_change_status`），系统字典「审批状态」增加「待生效」；到期生效的定时任务「人事异动到期生效」（`hr.changeApply`，每小时）由后端启动时自动登记。已有异动都已生效，不需要换算；「调薪生效」任务改为补同步所有已到期的调薪只是程序变化。升级后清空「字典数据」缓存 |
| `20261215_price_discount_permission.sql` | 价格折扣、重量、产品类型、客户执行价有效期与业务权限（issue #160）：订单 / 出入库单明细的行折扣（`discount_rate`、`discount_amount`，出入库明细另有 `orig_price`）和表头行折扣合计 `line_discount`，出入库草稿明细的折扣；物料单位重量 `wms_material.weight`、产品类型 `product_type`（业务字典 `wms_product_type`，平台和已有租户各一份），订单 / 出入库明细重量和表头合计重量（已有单据为 0，不回填）；客户执行价开始 / 结束日期（已有的为空，即长期有效），去掉 客户 × 物料 唯一约束改为普通索引；系统字典「执行价有效状态」`scm_price_validity`，价格控制方式增加「需审批」；按钮权限：修改销售单价、修改销售折扣、允许低于最低售价、允许低于成本价、采购 / 销售订单反审核、四种进销存草稿删除，按已有权限（按权限标识关联）授权给角色和套餐以保持原有行为，角色编码 gm、admin 且有销售订单审核的加两个豁免权限。与其他脚本没有依赖。升级后清空「用户权限」「字典数据」缓存（`login:perms:*`、`dict:*`） |
| `20261215_table_settings.sql` | 列表自定义（issue #160）：个人的列表设置（隐藏列、列宽、列顺序、自定义视图）保存到服务端 `sys_user_setting`（设置项标识 `table:页面标识`），设置项标识 `setting_key` 加长到 64 个字符。只修改列定义，与其他脚本没有依赖 |
| `20261216_file_storage.sql` | 多种文件存储方式：新表 `sys_storage_config`（存储配置，S3 兼容对象存储，平台级）；附件所在的存储 `sys_attachment.storage_id`（为空表示本地磁盘，已有附件不变）；菜单「系统管理 → 存储配置」（356，`sys:storage:list`，按钮 3560「存储新增」`sys:storage:add`、3561「存储修改」`sys:storage:edit`、3562「存储删除」`sys:storage:remove`、3563「迁移本地文件」`sys:storage:migrate`），平台专属，只有超级管理员使用。没有存储配置时仍使用本地磁盘。与其他脚本没有依赖。升级后清空「用户权限」缓存（`login:perms:*`） |
| `20261217_ledger_note.sql` | 往来对账逐笔核对备注、对账快照字段及编辑权限（3480），升级后清空用户权限缓存 |
| `20261217_material_volume.sql` | 物料单位体积（m³），未维护时为空，用于出入库运输估算 |
| `20261217_pos.sql` | POS 销售出库和收款关联，防止重复结账。沿用销售出库与收款单权限 |
| `20261220_shipment_self.sql` | 将已有的承运商 SELF（自提 / 自送）标为内置，发货时可不填运单号。升级后清空字典数据缓存 |
| `20261223_delivery_freight.sql` | 销售订单默认运费结算方式、物流发运现结账户和支出单关联（#199）。PostgreSQL 请改用 [专用脚本](postgresql/20261223_delivery_freight.sql)。历史单据不重算 |
| `20261224_project_tax.sql` | 项目税率取消固定的 6% 默认值，已有项目保留原值（#200）。[PostgreSQL 脚本](postgresql/20261224_project_tax.sql) |
| `20261224_material_stock.sql` | 增加独立库存属性，原有物料保持库存型（#202）。[PostgreSQL 脚本](postgresql/20261224_material_stock.sql) |
| `20261226_sku_inherit.sql` | 已生成的多规格 SKU 补上款式的品牌、产品类型、单位重量和体积，只填空值（#206）。[PostgreSQL 脚本](postgresql/20261226_sku_inherit.sql) |
| `20261228_production_quality.sql` | 生产与质量，一个脚本包含以下全部变更，新功能默认不启用。**生产**：工序委外（新表 `mes_op_outsource*`，工艺路线和工单工序的委外设置，加工费计入工单、完工入库和标准成本，内置审批流程未发布）、派工（`mes_dispatch`）、班次（`mes_shift`）、倒冲领料、MRP 分时段、设备点检（`mes_check_item`、`mes_equipment_check*`）。**质量**：不合格品处置明细（`qms_ncr_line`，已有处理单按原处置补一条）、检验单不良明细（`qms_inspection_defect`）、待检任务、报工与成品检验的数量对应（`mes_report_inspection`）、出货检验（`mes_oqc_lot`）、服务工单转质量处理。完工入库单按已有退料回填已冲减的材料成本（`mes_wo_doc.returned_cost`）。**菜单**：工序委外、派工、我的任务、设备点检、批次追溯和「撤销报工」按钮，按职责授权给内置角色，套餐中有相应原有页面的自动加入；工人使用的自定义角色须勾选「我的任务」「点检录入」。升级时正在审批的返工处置没有保存入库仓库，须拒绝或撤回后重新评审。升级后清空用户权限、字典数据缓存。[PostgreSQL 脚本](postgresql/20261228_production_quality.sql) |
| `20261228_business_consistency.sql` | 历史退款优惠[核对与回填](#历史退款优惠核对)、关单本位币尾差、原币行折扣、检验单旧版录入标记、工单计划数量历史、项目领料暂估及结转金额、订单行重新计价基准、退货优惠余额、订单币成交金额和优惠、草稿行优惠、交易草稿版本、行报价与本位币优惠、检验单及方案编辑与规则版本、账套结账互斥及成本版本、工资月份锁与考勤变动标记（旧版生成的草稿、审批中的工资表标记为[需要重新生成](#旧工资草稿)）、自动报告期间唯一键、在途调拨退回和损耗的实际成本（`wms_transfer_diff.back_cost`）。请在生产与质量脚本后执行。已执行过早期开发版的库请重跑本脚本，并处理输出的[返工、拆分和检验方案清单](#返工拆分和检验方案核对)。历史改价行保留升级时的履约数量和金额（只改过交期的、变更时新增后没有再改过价的不算改价，首次出入库之前改价的基准为 0），先进先出批次的来源工单与采购订单、冻结记录的序列号、补收补发的待补回余额（按原退货单还原，退货之后已重新计价的不再恢复，早期版本误填的一并更正）、工单各物料的领料成本结转表、来料待报废冻结状态及对应的报废出库单、检验实测值的保存长度，旧草稿按订单汇率读取原优惠。已有自动报告保留，新生成的自动报告按租户和期间认领。[PostgreSQL 脚本](postgresql/20261228_business_consistency.sql) |
| `20261229_charset_repair.sql` | 修复升级后新增的菜单、字典、审批流程名称显示为乱码，并补上因此漏掉的报废出库草稿与处理单的关联。以前的脚本没有声明连接字符集，在 Docker 容器内按旧命令执行时会出现。只还原乱码，没有乱码的库执行后没有变化。只用于 MySQL，PostgreSQL 不受影响。执行后清空字典数据缓存并重新登录 |

之后的变更按 `YYYYMMDD_名称.sql`（变更当天的日期）新增，并在上表中登记。

## 升级步骤

```bash
# 1. 备份数据库
mysqldump -uroot -p lemon_erp > lemon_erp_backup.sql

# 2. 按上表顺序逐个执行新增的升级脚本，出错时停止并核对前置脚本
mysql --default-character-set=utf8mb4 -uroot -p lemon_erp < sql/upgrade/20261106_v1.0.0.sql

# Docker 部署时
docker compose exec -T mysql sh -c 'mysql --default-character-set=utf8mb4 -uroot -p"$MYSQL_ROOT_PASSWORD" lemon_erp' < ../sql/upgrade/20261106_v1.0.0.sql
```

3. 部署新版本的后端和前端并重启；
4. 在「系统监控 → 缓存监控」中清空「用户权限」「字典数据」「系统参数」缓存（或删除 Redis 中 `login:perms:*`、`dict:*` 开头的键和 `settings:all`），使新的菜单、权限、字典立即生效。

Flowable 的 `ACT_*` 表不需要处理，后端启动时自动升级。

## 历史退款优惠核对

升级前保留备份，暂停旧版本的订单和出入库写入。先完成生产与质量升级，再运行对应数据库的 `20261228_business_consistency.sql`。前四轮曾运行开发版脚本的旧库也须重跑后者。脚本会使用当前连接的临时表，执行时请保留最后的核对结果集。

`scm_order_item.done_share` 含已退款但不再补发的合同优惠。`return_share` 记录其中已经退款的部分，单位为订单币种。以租户、订单和明细 ID 查找正式采购退货及销售退货，只累计 `replenish = 0` 的行。补收补发已经冲减了已消耗优惠，不能再记一次。旧退货单显示的优惠由四位单价倒推，改价后还按混合单价计算，不等于合同实际消耗的优惠，无论订单是否变更过都不能直接采用。脚本按正式出入库单的顺序逐笔重放已消耗优惠，重放后的数量和已消耗优惠与订单行完全一致时才写入。新交易的实际优惠可能包含手工调整，已经记录的合同退款余额保留原值。

`return_share_status` 取 0 表示首次加列时的存量行，1 表示已核对或新建行，−1 表示待核对。重跑只处理 0，不覆盖已完成的回填、新交易及已人工核对的结果。首次执行如果中断，部署新版前应重新执行完整脚本并核对结果。

| 核对原因 | 需要检查的内容 |
| --- | --- |
| `QUANTITY_MISMATCH` | 已退数量减补收补发数量应等于正式退款行数量。检查单据是否缺失或关联错误 |
| `CHECK_SOURCE_OR_RATE` | 检查物料、币种与当时的汇率。若多个原币分值可折算成同一本位币金额，须核对原单 |
| `MIXED_HISTORY` | 同一行混有旧版退款和已记录原币优惠的新版退款，分别核对合同优惠与实际优惠 |
| `INVALID_BALANCE`、`EXISTING_BALANCE` | 核对原合同、改单和每次退货。已退款的合同优惠须在 0 至已消耗优惠之间，不能用当前单价倒推 |
| `HISTORY_MISMATCH` | 无法由出入库单重放出当前的已消耗优惠（如入库时修改过订单优惠、单据缺失）。按原合同、变更单和每次出入库计算已退款部分 |
| `DISPLAYED_SHARE_VERIFIED` | 单独的清单，不阻止交易。已标为核对，但金额仍等于旧版显示的优惠（包括显示为 0），与重放结果不同，可能由本脚本的早期开发版写入。核对后按 `suggested_share` 更正 `return_share`，更正后若仍列出说明金额未变；人工确认无误的可以忽略 |
| `REVIEW_REQUIRED` | 此前已标记待核对，仍需按原始凭证复核 |

待核对行保留原金额。相关出入库、退货、重新计价和关单将被阻止。可用下面的只读查询查看仍需核对的业务。核对完成后由账套管理员在同一事务按租户、订单和行 ID 锁定目标，复查单据及当前状态，记录核对依据，写入经确认的订单币种退款优惠并将状态改为 1。不要直接批量解除标记。

```sql
SELECT i.tenant_id, o.order_no, i.order_id, i.id AS order_item_id, i.material_id,
       o.currency, i.return_qty, i.replenish_qty, i.done_share, i.return_share, i.return_share_status
FROM scm_order_item i
LEFT JOIN scm_order o ON o.tenant_id = i.tenant_id AND o.id = i.order_id
WHERE i.return_share_status <> 1
ORDER BY i.tenant_id, i.order_id, i.id;
```

## 旧工资草稿

旧版没有记录工资表生成后考勤、请假加班是否变动。升级脚本把没有月份记录的草稿和审批中的工资表标记为已变动，确认和审批通过时会提示重新生成。审批中的请先驳回或撤回。重新生成会保留手工调整的其他奖金、其他扣款和备注，请重新核对后确认。新版生成工资表时已建立月份记录，重跑脚本不影响已重新生成的草稿。

## 返工、拆分和检验方案核对

`20261228_business_consistency.sql` 输出以下只读清单：

| 清单 | 处理 |
| --- | --- |
| 返工单拆分树中不符的工单（`DIFFERENT_PRODUCT` 产品不同、`NORMAL_TYPE` 普通类型、`WRONG_MATERIALS` 没有计划领用产品本身、`NOT_CONSUMED` 已完工或关闭但实际领用不足） | 这些工单（包括母单）不计入处置要求的返工数量。草稿子单改回返工产品并保存，会恢复为返工工单；已下达的按实际情况补足返工工单的数量。补足前不能减少有效的返工数量 |
| 母单已被旧版删除的拆分子单 | `rework_qty` 为空的按独立工单正常使用。不为空的说明处置仍引用已删除的母单，核对返工是否完成，未核对前不能减少或删除 |
| 允收数过大的固定抽样方案 | 含定量项目的方案把允收数改到 199 及以下，再重新录入未确认的检验单 |
| 检验物料与工单产品不同的成品检验 | 检验后更换过产品，不再用于放行现在的产品。未完工的重新检验，已入库的按实际产品核对质量记录 |
| 改价前后都有出入库的订单行 | 旧版没有保存改价时已履约的数量，脚本按升级时的履约回填，会影响关单尾差。`qty_before_change` 为按时间推算的改价前履约数量，与 `pricing_base_qty` 不同时，按原始单据更正基准数量和对应的履约金额；一致的不用处理 |
| 待补回金额无法还原的订单行（`REPLENISH_AMOUNT_UNKNOWN`） | 升级前已补收、补发退货但还没有补回的，脚本按原退货单的金额还原。外币多行单据由本位币反算有多种可能时留空，应用按剩余合同金额推算。旧版改价后已经补回一部分、金额与退货时冲减的不同的，也留空按剩余合同金额计算，早期脚本已填写的一并更正。补回之前按原退货单核对，把原币冲减金额写入 `replenish_open_amount` |
| 已记账金额加待补金额超过合同的订单行（`REPLENISH_AMOUNT_EXCEEDED`） | 旧版按改价后的单价补收、补发，没有超收但已记账金额已达到或超过合同金额，待补余额记为 0，之后补回不再计价。多记的应收应付按合同核对后人工调整 |
| 退货与改价先后不明的订单行（`REPLENISH_ORDER_UNKNOWN`） | 补收、补发的退货与订单变更在同一秒，不能判断先后，脚本不处理。变更在退货之后的，待补数量已按新价并入合同，把 `replenish_open_qty`、`replenish_open_amount`、`replenish_open_share` 改为 0；变更在退货之前的，按原退货单填写后两项 |
| 变更是否重新计价不明的订单行（`REPLENISH_CHANGE_UNKNOWN`） | 只出现在运行过本版早期开发版的库：订单先有退货待补，再由早期开发版改过整单优惠或其他行。脚本保留现有的待补数量和金额，按退货单核对是否正确；已被早期脚本清零的不会列出，须按正式退货、补收和变更记录筛查 |
| 有小数冻结的序列号物料 | 无法按整件办理出库。在「库存冻结」中手工放行，再按实物办理报废出库或采购退货 |
| 预收预付已被单独删除的收付款单 | 单据的核销仍有效，不要手工冲回。需要撤销时删除收付款单（先删除其凭证），只撤销一次核销 |

## 同仓调拨和来料退货的历史记录

升级后同仓跨库位调拨正常验收不冲减调拨汇总。新处理的退回、损耗会记录实际冲回成本。升级前的处理记录保留空值。对没有冲回金额的旧差异，汇总按当时的成本单价逐笔舍入。缺少差异明细时，同价按明细金额比例估算，差价按原调出成本单价估算。跨仓调拨仍取调出仓的退回流水。新处理的最后一批会按同一物料、批次的实际在途成本余额结清。历史已超额冲回的流水不自动改写，正向在途单按物料、批次分别限定可冲回的成本，避免一批多冲的尾差扣减同单其他批次的金额，必要时请对照原始单据核账。

旧版来料判退后的部分采购退货可能没有独立的已退货冻结行。若原处理单仍有待挑选或待退货数量，请按入库单、检验单、退货单和实际库存核对。历史手工放行、退货和其他处置可能同时存在，升级脚本不据数量差自动放行。

## 编写约定

- 一个 PR 只新增一个升级脚本（MySQL、PostgreSQL 各一份同名文件），直接从上个版本升级到最终结构；开发过程中的中间结构不保留，合并前整理好
- MySQL 脚本在开头的注释之后写 `SET NAMES utf8mb4;`，避免客户端默认字符集不同时写入乱码
- 可重复执行：建表用 `CREATE TABLE IF NOT EXISTS`；加列、加索引前查询 `information_schema` 判断是否已存在；插入数据用 `INSERT ... SELECT ... WHERE NOT EXISTS`；数据换算要能判断是否已经换算过
- 不依赖自增 ID：按编码、路由地址、权限标识、角色编码关联
- 多租户：业务字典等租户数据写平台租户（`tenant_id` = 1），并给已有租户各复制一份
- 同时修改 `sql/init.sql`，保证「旧版本 init.sql + 升级脚本」与「新版本 init.sql」得到相同的表结构和初始数据
