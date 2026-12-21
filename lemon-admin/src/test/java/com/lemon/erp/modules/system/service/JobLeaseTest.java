package com.lemon.erp.modules.system.service;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import static org.junit.jupiter.api.Assertions.*;

class JobLeaseTest {
    @Test void twoNodesShareSlotsAndRejectLateUnlock() {
        var db = new JdbcTemplate(new DriverManagerDataSource("jdbc:h2:mem:jobLease;MODE=MySQL;DB_CLOSE_DELAY=-1"));
        db.execute("CREATE TABLE sys_job(id BIGINT PRIMARY KEY,claim_until TIMESTAMP,claim_token VARCHAR(36),schedule_slot BIGINT)");
        db.update("INSERT INTO sys_job(id) VALUES(1)");
        var one = new JobLease(db);
        var two = new JobLease(db);
        String first = one.acquire(1,10L);
        assertNotNull(first);
        one.renew();
        assertNull(two.acquire(1,null));
        one.release(1,first);
        assertNull(two.acquire(1,10L));
        String next = two.acquire(1,11L);
        assertNotNull(next);
        one.release(1,first);
        assertNull(one.acquire(1,null));
        two.release(1,next);
        assertNotNull(one.acquire(1,null));
    }
}
