package com.lemon.erp.modules.cad;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import static java.math.BigDecimal.valueOf;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CadQuantityTest {
    @Test void roundOnlyAfterConversion() {
        var plate = new CadController.Measure("plate",valueOf(100),null,valueOf(5),valueOf(7850));
        var row = new CadController.Part("A",1,"0",1d,2d,"板","S","",BigDecimal.ONE,valueOf(100),
                22L,"t",null,false,null,plate,null);
        assertEquals(new BigDecimal("0.0004"),CadQuantity.suggested(row));
    }
}
