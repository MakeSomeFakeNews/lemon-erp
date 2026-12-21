package com.lemon.erp.modules.cad;

import com.lemon.erp.framework.file.FileStorageService;
import com.lemon.erp.framework.tenant.TenantContext;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import java.util.zip.ZipInputStream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

@Component
@RequiredArgsConstructor
@Slf4j
public class CadParser {
    record Job(long tenant, long task, Long storage, String path) {}
    private final Semaphore slots = new Semaphore(2);
    private final FileStorageService files;
    private final JdbcTemplate db;
    private final ObjectMapper json;
    private final org.springframework.transaction.support.TransactionTemplate tx;

    @TransactionalEventListener
    public void start(Job job) {
        new Thread(() -> TenantContext.runAs(job.tenant(), () -> run(job)), "cad-worker").start();
    }

    String geometry(Job job) throws Exception {
        if (!slots.tryAcquire()) throw new IOException("CAD worker busy");
        try {
            return parse(job);
        } finally {
            slots.release();
        }
    }

    // 解析子进程最多 90 秒。五分钟租约过期后换代领取，迟到的结果不得覆盖新一代。
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 15000, initialDelay = 15000)
    public void recover() {
        if (slots.availablePermits() == 0) return;
        db.query("""
                SELECT t.tenant_id,t.id,d.storage_id,d.storage_path FROM cad_parse_task t
                JOIN cad_document d ON d.tenant_id=t.tenant_id AND d.id=t.document_id
                WHERE t.status='QUEUED' OR (t.status='RUNNING' AND t.update_time < ?)
                ORDER BY t.id LIMIT 8
                """, (rs,n) -> new Job(rs.getLong(1),rs.getLong(2),rs.getObject(3,Long.class),rs.getString(4)),
                java.time.LocalDateTime.now().minusMinutes(5)).forEach(this::start);
    }

    private void run(Job job) {
        if (!slots.tryAcquire()) return;
        try {
            Integer previous = db.queryForObject("SELECT attempt FROM cad_parse_task WHERE tenant_id=? AND id=?",
                    Integer.class,job.tenant(),job.task());
            if (previous == null || db.update("""
                    UPDATE cad_parse_task SET status='RUNNING',attempt=attempt+1,update_time=CURRENT_TIMESTAMP
                    WHERE tenant_id=? AND id=? AND attempt=? AND
                    (status='QUEUED' OR (status='RUNNING' AND update_time < ?))
                    """,job.tenant(),job.task(),previous,java.time.LocalDateTime.now().minusMinutes(5)) != 1) return;
            int attempt = previous + 1;
            String output = null;
            try {
                if (attempt > 3) throw new IOException("retry limit");
                String parsed = parse(job);
                if (!json.readTree(parsed).path("layouts").isArray()) throw new IOException("bad output");
                output = parsed;
            } catch (Exception ex) {
                log.warn("DWG task {} failed",job.task(),ex);
            }
            String result = output;
            tx.executeWithoutResult(ignored -> finish(job, attempt, result));
        } finally {
            slots.release();
        }
    }

    void finish(Job job,int attempt,String result) {
        String status = result == null ? "FAILED" : "READY";
        String error = result == null ? "解析失败，请检查图纸版本、文件大小及解析服务，或重新解析" : null;
        if (db.update("""
                UPDATE cad_parse_task SET status=?,result=?,error_message=?
                WHERE tenant_id=? AND id=? AND attempt=? AND status='RUNNING'
                """,status,result,error,job.tenant(),job.task(),attempt) != 1) return;
        db.update("""
                INSERT INTO cad_operation_log(tenant_id,order_id,action,detail,create_by)
                SELECT d.tenant_id,d.order_id,?,?,COALESCE(t.requested_by,d.create_by) FROM cad_parse_task t JOIN cad_document d
                ON d.id=t.document_id AND d.tenant_id=t.tenant_id WHERE t.id=? AND t.tenant_id=?
                ""","PARSE_"+status,"任务 #"+job.task()+" 执行 "+attempt,job.task(),job.tenant());
    }

    private String parse(Job job) throws Exception {
        Path directory = Files.createTempDirectory("lemon-cad-");
        Path output = directory.resolve("result.json");
        try (var object = files.openAttachment(job.storage(), job.path())) {
            try (var archive = CadParser.class.getResourceAsStream("/cad-worker.zip")) {
                if (archive == null) throw new IOException("Missing CAD worker bundle");
                try (var zip = new ZipInputStream(archive)) {
                    for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                        Path target = directory.resolve(entry.getName()).normalize();
                        if (!directory.equals(target.getParent()) || !entry.getName().endsWith(".jar"))
                            throw new IOException("Invalid CAD worker bundle");
                        Files.copy(zip, target);
                    }
                }
            }
            String executable = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
            ProcessBuilder builder = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", executable).toString(),
                    "-Xmx512m", "-Djava.awt.headless=true", "-Djava.io.tmpdir=" + directory,
                    "-cp", "*", "com.lemon.erp.cadworker.DrawingWorker").directory(directory.toFile());
            builder.environment().keySet().removeIf(k -> !java.util.Set.of("PATH","SYSTEMROOT","TEMP","TMP","WINDIR")
                    .contains(k.toUpperCase(java.util.Locale.ROOT)));
            Process child = builder.redirectOutput(output.toFile()).redirectError(ProcessBuilder.Redirect.DISCARD).start();
            child.onExit().orTimeout(90, TimeUnit.SECONDS).exceptionally(e -> child.destroyForcibly());
            try {
                try (var stdin = child.getOutputStream()) {
                    object.in().transferTo(stdin);
                }
                if (child.waitFor() != 0 || Files.size(output) > 15_000_000) throw new IOException("parser exit or size limit");
                return Files.readString(output);
            } finally {
                child.destroyForcibly().waitFor();
            }
        } finally {
            try (var paths = Files.walk(directory)) {
                for (Path file : paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(file);
            }
        }
    }
}
