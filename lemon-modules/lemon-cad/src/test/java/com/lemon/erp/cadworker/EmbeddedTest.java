package com.lemon.erp.cadworker;

import java.io.*;
import org.junit.jupiter.api.Test;
import org.apache.poi.hssf.usermodel.HSSFWorkbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.ss.usermodel.Workbook;
import static org.junit.jupiter.api.Assertions.*;

class EmbeddedTest {
    @Test void multipleSheetsAndObjects() throws Exception {
        var reader=new Embedded();
        for(Workbook book:new Workbook[]{new HSSFWorkbook(),new XSSFWorkbook()}) {
            try(book) {
                for(String title:new String[]{"梁","管"}) {
                    var sheet=book.createSheet(title);
                    var header=sheet.createRow(2);
                    header.createCell(0).setCellValue("材料名称");
                    header.createCell(1).setCellValue("规格型号");
                    header.createCell(2).setCellValue("数量（件）");
                    var row=sheet.createRow(3);
                    row.createCell(0).setCellValue(title);
                    row.createCell(1).setCellValue("80×40");
                    row.createCell(2).setCellValue(3);
                }
                var out=new ByteArrayOutputStream();
                out.write(new byte[22]);
                book.write(out);
                var result=reader.read(out.toByteArray());
                assertEquals(2,result.items().size(),result.detail());
                assertEquals("管/4",result.items().get(result.items().size()-1).key());
                assertEquals("3",result.items().get(0).qty());
                assertTrue(reader.read(new byte[]{1,2}).items().isEmpty());
            }
        }
    }

    @Test void bitmapStreamsInsideIndependentContainers() throws Exception {
        var reader=new Embedded();
        for(String type:java.util.List.of("PNG","BMP","JPEG")) {
            var payload=new ByteArrayOutputStream();
            assertTrue(javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(32,18,1),type,payload));
            try(var fs=new org.apache.poi.poifs.filesystem.POIFSFileSystem()) {
                fs.createDocument(new ByteArrayInputStream(payload.toByteArray()),"Package");
                var bytes=new ByteArrayOutputStream();
                fs.writeFilesystem(bytes);
                var result=reader.read(bytes.toByteArray());
                assertEquals(type,result.type());
                assertTrue(result.preview().startsWith("iVBOR"));
                assertTrue(result.items().isEmpty());
            }
        }
    }
}
