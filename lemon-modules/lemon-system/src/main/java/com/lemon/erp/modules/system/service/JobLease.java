package com.lemon.erp.modules.system.service;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** sys_job 在租户循环之外，每个 Cron 触发时刻只允许一个节点领取。 */
@Component
@RequiredArgsConstructor
class JobLease {
    private final JdbcTemplate db;
    private final Map<Long,String> held = new ConcurrentHashMap<>();

    String acquire(long id, Long slot) {
        String token = UUID.randomUUID().toString();
        int changed = db.update("""
                UPDATE sys_job SET claim_token=?, claim_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP),
                  schedule_slot=COALESCE(?,schedule_slot)
                WHERE id=? AND (claim_until IS NULL OR claim_until<CURRENT_TIMESTAMP)
                  AND (? IS NULL OR schedule_slot IS NULL OR schedule_slot<?)
                """,token,slot,id,slot,slot);
        if (changed != 1) return null;
        held.put(id,token);
        return token;
    }

    @Scheduled(fixedDelay=60000)
    public void renew() {
        held.forEach((id,token) -> db.update("""
                UPDATE sys_job SET claim_until=TIMESTAMPADD(MINUTE,5,CURRENT_TIMESTAMP)
                WHERE id=? AND claim_token=?
                """,id,token));
    }

    void release(long id, String token) {
        held.remove(id,token);
        db.update("UPDATE sys_job SET claim_until=NULL,claim_token=NULL WHERE id=? AND claim_token=?",id,token);
    }
}
