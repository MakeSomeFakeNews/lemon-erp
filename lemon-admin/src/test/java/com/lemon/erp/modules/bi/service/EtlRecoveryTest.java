package com.lemon.erp.modules.bi.service;
import com.lemon.erp.modules.bi.mapper.*;
import com.lemon.erp.modules.bi.model.EtlTrigger;
import com.lemon.erp.modules.bi.entity.BiEtlLog;
import com.lemon.erp.framework.tenant.TenantContext;
import org.springframework.transaction.support.TransactionTemplate;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
class EtlRecoveryTest {
 @Test void secondRun(){
  var logs=mock(BiEtlLogMapper.class);
  doAnswer(i->{((BiEtlLog)i.getArgument(0)).setId(1L);return 1;}).when(logs).insert(any(BiEtlLog.class));
  doThrow(new RuntimeException("log unavailable")).doReturn(1).when(logs).updateById(any(BiEtlLog.class));
  var tx=mock(TransactionTemplate.class);
  doReturn(Map.of("sales",1)).when(tx).execute(any());
  var etl=new BiEtlService(mock(BiEtlMapper.class),logs,tx);
  TenantContext.runAs(1L,()->{
   assertThrows(RuntimeException.class,()->etl.run(EtlTrigger.MANUAL));
   assertDoesNotThrow(()->etl.run(EtlTrigger.MANUAL));
  });
 }
}
