package com.lemon.erp.modules.cad;

import com.lemon.erp.common.exception.BizException;
import com.lemon.erp.common.result.R;
import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.rule.BizRules;
import com.lemon.erp.framework.security.SecurityUtils;
import com.lemon.erp.modules.scm.entity.ScmOrder;
import com.lemon.erp.modules.scm.entity.ScmOrderItem;
import com.lemon.erp.modules.scm.mapper.ScmOrderMapper;
import com.lemon.erp.modules.scm.model.OrderKind;
import com.lemon.erp.modules.scm.model.OrderStatus;
import com.lemon.erp.modules.scm.service.ScmOrderService;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

import static com.lemon.erp.modules.cad.CadLifecycle.tenant;

@RestController
@RequestMapping("/cad/orders/{order}")
@PreAuthorize("@ss.hasPerm('scm:sales:edit')")
@RequiredArgsConstructor
public class CadController {
    private final JdbcTemplate db;
    private final ScmOrderService orders;
    private final ScmOrderMapper mapper;
    private final FileStorageService files;
    private final ApplicationEventPublisher events;
    private final ObjectMapper json;
    private final BizRules rules;
    private final CadLifecycle audit;
    private final CadParser parser;

    private ScmOrder access(long order, boolean write) {
        if (!rules.bool(CadLifecycle.KEY)) throw new BizException("功能未启用");
        if (write) {
            var locked=mapper.selectOne(com.baomidou.mybatisplus.core.toolkit.Wrappers.<ScmOrder>lambdaQuery().eq(ScmOrder::getId,order).last("FOR UPDATE"));
            if (locked==null || locked.getStatus()!=OrderStatus.DRAFT) throw new BizException("仅限订单草稿");
        }
        return orders.detail(OrderKind.SALES,order);
    }

    private ScmOrderItem check(long order,long item,int revision) {
        var line=access(order,true).getItems().stream().filter(i->i.getId()==item).findFirst()
                .orElseThrow(()->new BizException("订单行已变更，请刷新"));
        var versions=db.queryForList("SELECT revision FROM cad_order_binding WHERE tenant_id=? AND item_id=? FOR UPDATE",Integer.class,tenant(),item);
        if ((versions.isEmpty()?0:versions.get(0))!=revision) throw new BizException("版本已变更，请刷新后再操作");
        return line;
    }

    @GetMapping
    public R<?> state(@PathVariable long order) {
        var so=access(order,false);
        var bindings=db.queryForList("SELECT item_id,task_id,status,revision,review,snapshot_id FROM cad_order_binding WHERE tenant_id=? AND order_id=?",tenant(),order);
        var tasks=db.queryForList("""
                SELECT t.id,t.status,t.error_message,d.file_name,d.sha256,d.create_time,t.update_time FROM cad_parse_task t
                JOIN cad_document d ON d.id=t.document_id AND d.tenant_id=t.tenant_id
                WHERE d.tenant_id=? AND d.order_id=? ORDER BY t.id DESC
                """,tenant(),order);
        var history=db.queryForList("SELECT id,item_id,action,create_by,create_time FROM cad_operation_log WHERE tenant_id=? AND order_id=? ORDER BY id DESC LIMIT 100",tenant(),order);
        return R.ok(Map.of("order",so,"bindings",bindings,"tasks",tasks,"history",history));
    }

    @GetMapping("/progress/{taskId}")
    public R<?> progress(@PathVariable long order, @PathVariable long taskId) {
        access(order,false);
        return R.ok(Map.of("status", task(order,taskId).get("status")));
    }

    @GetMapping("/history/{id}")
    public R<?> history(@PathVariable long order,@PathVariable long id) {
        access(order,false);
        return R.ok(Map.of("detail",db.queryForObject("SELECT detail FROM cad_operation_log WHERE tenant_id=? AND order_id=? AND id=?",String.class,tenant(),order,id)));
    }

    private Map<String,Object> task(long order,long id) {
        var list=db.queryForList("""
                SELECT d.id,d.storage_id,d.storage_path,t.status FROM cad_document d JOIN cad_parse_task t
                ON t.document_id=d.id AND t.tenant_id=d.tenant_id WHERE d.tenant_id=? AND d.order_id=? AND t.id=?
                """,tenant(),order,id);
        if (list.isEmpty()) throw new BizException("找不到订单图纸");
        return list.get(0);
    }

    @GetMapping("/file/{id}")
    public void download(@PathVariable long order,@PathVariable long id,HttpServletResponse response) throws IOException {
        access(order,false);
        var doc=task(order,id);
        response.setContentType("application/octet-stream");
        response.setHeader("Content-Disposition","attachment; filename=drawing-"+id+".dwg");
        try (var file=files.openAttachment((Long)doc.get("storage_id"),(String)doc.get("storage_path"))) {
            file.in().transferTo(response.getOutputStream());
        }
        audit.log(order,null,"DOWNLOAD",String.valueOf(id));
    }

    @GetMapping("/preview/{id}")
    public R<?> preview(@PathVariable long order,@PathVariable long id) {
        access(order,false);
        if (!"READY".equals(task(order,id).get("status"))) throw new BizException("解析尚未完成");
        return R.ok(json.readTree(result(id)));
    }

    @GetMapping("/preview/{id}/geometry")
    public R<?> geometry(@PathVariable long order,@PathVariable long id) {
        access(order,false);
        var doc=task(order,id);
        if (!"READY".equals(doc.get("status"))) throw new BizException("解析尚未完成");
        var job=new CadParser.Job(tenant(),id,(Long)doc.get("storage_id"),(String)doc.get("storage_path"));
        try {
            return R.ok(json.readTree(parser.geometry(job)));
        } catch (Exception ex) {
            throw new BizException("暂时无法加载高清图，请稍后重试或下载原图");
        }
    }

    private String result(long task) {
        return db.queryForObject("SELECT result FROM cad_parse_task WHERE tenant_id=? AND id=? AND status='READY'",String.class,tenant(),task);
    }

    private long insert(String sql,Object... args) {
        db.update(sql,args);
        return db.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
    }

    static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    private long schedule(long doc,Long storage,String path) {
        long id=insert("INSERT INTO cad_parse_task(tenant_id,document_id,status,parser_version,requested_by) VALUES(?,?,'QUEUED','aspose-26.10-v3',?)",tenant(),doc,SecurityUtils.getUserId());
        events.publishEvent(new CadParser.Job(tenant(),id,storage,path));
        return id;
    }

    @PostMapping("/{item}/bind")
    @Transactional(rollbackFor=Exception.class)
    public R<?> bind(@PathVariable long order,@PathVariable long item,@RequestParam int revision,
                     @RequestParam(required=false) MultipartFile file,@RequestParam(required=false) Long taskId,
                     @RequestParam(defaultValue="false") boolean retry) throws IOException {
        ScmOrderItem line;
        long id;
        if (file!=null) {
            access(order,false);
            String name=file.getOriginalFilename();
            if (name==null || !name.toLowerCase(Locale.ROOT).endsWith(".dwg") || name.length()>255 || file.getSize()>32L*1024*1024)
                throw new BizException("请选择不超过 32 MB 的 DWG 文件");
            String digest;
            try (var in = new java.security.DigestInputStream(file.getInputStream(),MessageDigest.getInstance("SHA-256"))) {
                byte[] header=in.readNBytes(64);
                if (header.length<64 || !new String(header,0,6,StandardCharsets.US_ASCII).matches("AC10[0-9]{2}"))
                    throw new BizException("文件头无效，请上传 DWG 原图");
                in.transferTo(java.io.OutputStream.nullOutputStream());
                digest=HexFormat.of().formatHex(in.getMessageDigest().digest());
            } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
            var stored=files.storeAttachment(file,32L*1024*1024);
            org.springframework.transaction.support.TransactionSynchronizationManager.registerSynchronization(
                    new org.springframework.transaction.support.TransactionSynchronization() {
                        @Override public void afterCompletion(int completion) {
                            if (completion == STATUS_ROLLED_BACK) files.deleteAttachment(stored.storageId(),stored.path());
                        }
                    });
            line=check(order,item,revision);
            long doc=insert("INSERT INTO cad_document(tenant_id,order_id,file_name,sha256,storage_id,storage_path,create_by) VALUES(?,?,?,?,?,?,?)",
                    tenant(),order,name,digest,stored.storageId(),stored.path(),SecurityUtils.getUserId());
            id=schedule(doc,stored.storageId(),stored.path());
        } else {
            line=check(order,item,revision);
            if (taskId==null) throw new BizException("请选择图纸");
            var doc=task(order,taskId);
            id=retry?schedule(((Number)doc.get("id")).longValue(),(Long)doc.get("storage_id"),(String)doc.get("storage_path")):taskId;
        }
        db.update("""
                INSERT INTO cad_order_binding(tenant_id,order_id,item_id,material_id,task_id,status) VALUES(?,?,?,?,?,'PENDING')
                ON DUPLICATE KEY UPDATE task_id=?,status='PENDING',revision=revision+1,review=NULL,snapshot_id=NULL
                """,tenant(),order,item,line.getMaterialId(),id,id);
        audit.log(order,item,file!=null?"UPLOAD":retry?"RETRY":"BIND",String.valueOf(id));
        return R.ok(id);
    }

    @PostMapping("/{item}/detach")
    @Transactional
    public R<?> detach(@PathVariable long order,@PathVariable long item,@RequestParam int revision) {
        check(order,item,revision);
        db.update("UPDATE cad_order_binding SET status='DETACHED',revision=revision+1 WHERE tenant_id=? AND item_id=?",tenant(),item);
        audit.log(order,item,"DETACH","恢复普通用料");
        return R.ok();
    }

    public record Measure(String shape,BigDecimal width,BigDecimal height,BigDecimal thickness,BigDecimal density) {}
    public record Part(String id,Integer no,String layer,Double x,Double y,String name,String spec,String raw,BigDecimal count,BigDecimal length,Long materialId,
                       String unit,BigDecimal qty,boolean excluded,String note,Measure measure,String linkedId) {
        String signature() {
            return hash((name.trim()+"|"+spec.trim().toUpperCase(Locale.ROOT)).getBytes(StandardCharsets.UTF_8));
        }
        boolean matchable() { return name!=null && !name.isBlank() && spec!=null && !spec.isBlank(); }
    }

    @PostMapping("/match")
    public R<?> match(@PathVariable long order,@RequestBody List<Part> parts) {
        access(order,false);
        if (parts.size()>500) throw new BizException("请缩小选区");
        Map<String,Object> matches=new HashMap<>();
        var candidates = parts.stream().filter(Part::matchable).toList();
        // 保留数据库排序规则与多义拦截。每组最多返回 100 行。
        for (int from=0; from<candidates.size(); from+=50) {
            var sql = new StringJoiner(" UNION ALL ");
            List<Object> args = new ArrayList<>();
            int end = Math.min(from+50,candidates.size());
            for (int i=from; i<end; i++) {
                Part p = candidates.get(i);
                sql.add("(SELECT " + i + " " + """
                         AS seq,m.id,m.unit,m.code,m.name,m.spec FROM wms_material m
                         WHERE m.tenant_id=? AND m.status=1 AND ((m.name=? AND m.spec=?) OR EXISTS
                         (SELECT 1 FROM cad_material_mapping a WHERE a.tenant_id=m.tenant_id
                          AND a.material_id=m.id AND a.signature=?)) LIMIT 2)
                        """);
                Collections.addAll(args,tenant(),p.name(),p.spec(),p.signature());
            }
            Set<Integer> seen = new HashSet<>();
            for (var option : db.queryForList(sql.toString(),args.toArray())) {
                int index = ((Number)option.remove("seq")).intValue();
                String key = candidates.get(index).id();
                if (seen.add(index)) matches.put(key,option);
                else matches.remove(key);
            }
        }
        return R.ok(matches);
    }

    public record Review(int revision,long taskId,String layout,List<Double> region,boolean checked,List<Part> rows) {}

    @PostMapping("/{item}/review")
    @Transactional
    public R<?> review(@PathVariable long order,@PathVariable long item,@RequestParam boolean confirm,@RequestBody Review req) {
        var line=check(order,item,req.revision());
        if (req.rows()==null || req.rows().size()>500 || req.revision()<1 || req.layout()==null)
            throw new BizException("请选择布局，单次复核最多 500 行");
        var binding=db.queryForList("SELECT id FROM cad_order_binding WHERE tenant_id=? AND item_id=? AND task_id=? AND status IN ('PENDING','CONFIRMED')",
                Long.class,tenant(),item,req.taskId());
        if (binding.isEmpty() || !"READY".equals(task(order,req.taskId()).get("status"))) throw new BizException("图纸已变更或未解析");
        long id=binding.get(0);
        if (confirm) verifySource(req,result(req.taskId()));
        String review=json.writeValueAsString(req);
        if (review.length()>1_000_000) throw new BizException("复核内容过长");
        Map<Long,BigDecimal> totals=new TreeMap<>();
        Map<Long,String> units=new HashMap<>();
        List<Object[]> details = new ArrayList<>();
        List<Object[]> mappings = new ArrayList<>();
        Map<Long,String> enabled = new HashMap<>();
        var ids = req.rows().stream().filter(p -> confirm && !p.excluded()).map(Part::materialId)
                .filter(Objects::nonNull).distinct().sorted().toList();
        if (!ids.isEmpty()) {
            List<Object> args = new ArrayList<>();
            args.add(tenant());
            args.addAll(ids);
            db.query("SELECT id,unit FROM wms_material WHERE tenant_id=? AND status=1 AND id IN (" +
                    String.join(",",Collections.nCopies(ids.size(),"?")) + ") ORDER BY id FOR UPDATE",
                    (org.springframework.jdbc.core.RowCallbackHandler) rs -> enabled.put(rs.getLong(1),rs.getString(2)),args.toArray());
        }
        Set<String> rowIds=new HashSet<>();
        for (Part p:req.rows()) {
            if(p.id()==null || !rowIds.add(p.id())) throw new BizException("标注编号为空或重复");
        }
        for (Part p:req.rows()) {
            if(p.linkedId()!=null && (p.linkedId().equals(p.id()) || !rowIds.contains(p.linkedId())))
                throw new BizException("关联构件必须是本次复核中的其他标注");
            details.add(new Object[]{tenant(),id,req.revision()+1,json.writeValueAsString(p)});
            if (!confirm || p.excluded()) continue;
            if (p.materialId()==null || p.materialId().equals(line.getMaterialId()) || p.unit()==null ||
                    p.qty()==null || p.qty().signum()<=0 || p.qty().stripTrailingZeros().scale()>4)
                throw new BizException("请为每项选择不同于成品的物料，填写正数净用量，最多四位小数");
            BigDecimal suggested = CadQuantity.suggested(p);
            if (suggested != null && p.qty().compareTo(suggested) != 0 && (p.note() == null || p.note().isBlank()))
                throw new BizException("标注 " + p.id() + " 计算值为 " + suggested + "，手工调整请填写复核说明");
            if (!p.unit().equals(enabled.get(p.materialId()))) throw new BizException("物料已停用或基本单位不一致");
            totals.merge(p.materialId(),p.qty(),BigDecimal::add);
            units.put(p.materialId(),p.unit());
            if (p.matchable()) mappings.add(new Object[]{tenant(),p.signature(),p.materialId(),p.materialId()});
        }
        if (!details.isEmpty()) db.batchUpdate("INSERT INTO cad_material_item(tenant_id,binding_id,revision,detail) VALUES(?,?,?,?)",details);
        if (!mappings.isEmpty()) db.batchUpdate("INSERT INTO cad_material_mapping(tenant_id,signature,material_id) VALUES(?,?,?) ON DUPLICATE KEY UPDATE material_id=?",mappings);
        Long snapshot=null;
        if (confirm) {
            if (totals.isEmpty()) throw new BizException("至少需要一种有效物料");
            snapshot=insert("INSERT INTO cad_bom_snapshot(tenant_id,binding_id,task_id,product_id,order_qty,review,create_by) VALUES(?,?,?,?,?,?,?)",
                    tenant(),id,req.taskId(),line.getMaterialId(),line.getQty(),review,SecurityUtils.getUserId());
            List<Object[]> components = new ArrayList<>();
            for (var entry:totals.entrySet()) {
                if (entry.getValue().compareTo(BigDecimal.TEN.pow(12))>=0) throw new BizException("单套用量超限");
                components.add(new Object[]{tenant(),snapshot,entry.getKey(),entry.getValue(),units.get(entry.getKey())});
            }
            db.batchUpdate("INSERT INTO cad_bom_snapshot_item(tenant_id,snapshot_id,material_id,unit_qty,unit) VALUES(?,?,?,?,?)",components);
        }
        db.update("UPDATE cad_order_binding SET status=?,revision=revision+1,review=?,snapshot_id=? WHERE tenant_id=? AND id=?",
                confirm?"CONFIRMED":"PENDING",review,snapshot,tenant(),id);
        audit.log(order,item,confirm?"CONFIRM":"SAVE",review);
        return R.ok();
    }

    private void verifySource(Review req,String source) {
        if (!req.checked()) throw new BizException("请核对选区、重复标注、漏项和计量单位");
        var region=req.region();
        if (region!=null && (region.size()!=4 || region.stream().anyMatch(n->n==null || !Double.isFinite(n))
                || region.get(0)>=region.get(2) || region.get(1)>=region.get(3))) throw new BizException("选区异常");
        Set<String> ids=new HashSet<>();
        for (var layout:json.readTree(source).path("layouts")) {
            if (!req.layout().equals(layout.path("name").asString())) continue;
            for (var row:layout.path("rows")) {
                double x=row.path("x").asDouble(),y=row.path("y").asDouble();
                if (region==null || x>=region.get(0) && x<=region.get(2) && y>=region.get(1) && y<=region.get(3))
                    ids.add(row.path("id").asString());
            }
            for (Part p:req.rows()) {
                if (p.id()==null || (!p.id().startsWith("manual:") && !ids.remove(p.id())))
                    throw new BizException("存在重复或选区外标注");
            }
            if (!ids.isEmpty()) throw new BizException("选区标注不完整，请重新选取");
            return;
        }
        throw new BizException("布局不存在");
    }
}
