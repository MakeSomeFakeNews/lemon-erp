package com.lemon.erp.cadworker;

import org.apache.poi.poifs.filesystem.POIFSFileSystem;
import org.apache.poi.ss.usermodel.*;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;
import java.io.*;
import java.awt.image.BufferedImage;
import java.util.*;

/** Read only. Never launch linked programs, follow links or evaluate formulas. */
final class Embedded {
    record Item(String key,String name,String spec,String qty) {}
    record Result(String type,String detail,String preview,List<Item> items) {}
    private static final byte[] CFB=HexFormat.of().parseHex("d0cf11e0a1b11ae1");
    private static final byte[] ZIP={80,75,3,4};
    private int remaining=3_000_000;

    private static int find(byte[] data,byte[] magic) {
        for(int i=0;i<=Math.min(4096,data.length-magic.length);i++)
            if(Arrays.equals(data,i,i+magic.length,magic,0,magic.length)) return i;
        return -1;
    }

    Result read(byte[] data) {
        try {
            int start=find(data,CFB);
            if(start>=0) {
                try(var fs=new POIFSFileSystem(new ByteArrayInputStream(data,start,data.length-start))) {
                    var root=fs.getRoot();
                    if(root.hasEntry("Workbook") || root.hasEntry("Book"))
                        return table(WorkbookFactory.create(fs));
                    for(String name:List.of("Package","\1Ole10Native")) {
                        if(!root.hasEntry(name)) continue;
                        try(var in=fs.createDocumentInputStream(name)) {
                            if(name.endsWith("Native")) in.skipNBytes(4);
                            byte[] payload=in.readNBytes(16_777_217);
                            if(payload.length>16_777_216) throw new IOException();
                            if(payload.length>=2 && payload[0]=='B' && payload[1]=='M') return bitmap(payload,"BMP");
                            if(find(payload,HexFormat.of().parseHex("89504e470d0a1a0a"))==0) return bitmap(payload,"PNG");
                            if(find(payload,HexFormat.of().parseHex("ffd8ff"))==0) return bitmap(payload,"JPEG");
                            int pos=find(payload,ZIP);
                            if(pos>=0) return table(WorkbookFactory.create(new ByteArrayInputStream(payload,pos,payload.length-pos)));
                        }
                    }
                }
            } else {
                int pos=find(data,ZIP);
                if(pos>=0) return table(WorkbookFactory.create(new ByteArrayInputStream(data,pos,data.length-pos)));
            }
            return new Result("未知对象","无支持的数据流，需核对原图",null,List.of());
        } catch(Exception ex) {
            return new Result("读取失败","格式异常、加密或超过限制，请核对原图",null,List.of());
        }
    }

    private Result bitmap(byte[] data,String format) throws IOException {
        try(var in=new MemoryCacheImageInputStream(new ByteArrayInputStream(data))) {
            var reader=ImageIO.getImageReadersByFormatName(format).next();
            try {
                reader.setInput(in);
                int w=reader.getWidth(0),h=reader.getHeight(0);
                String size=w+" × "+h+" px";
                if(w<=0 || h<=0 || (long)w*h>20_000_000 || remaining<=0)
                    return new Result(format,size+" · 超出预览限制",null,List.of());
                double factor=Math.min(1,1600d/Math.max(w,h));
                var image=new BufferedImage(Math.max(1,(int)(w*factor)),Math.max(1,(int)(h*factor)),BufferedImage.TYPE_INT_RGB);
                var g=image.createGraphics();
                try { g.drawImage(reader.read(0),0,0,image.getWidth(),image.getHeight(),null); }
                finally { g.dispose(); }
                var out=new ByteArrayOutputStream();
                ImageIO.write(image,"png",out);
                String preview=out.size()<=remaining?Base64.getEncoder().encodeToString(out.toByteArray()):null;
                if(preview!=null) remaining-=out.size();
                return new Result(format,size+(preview==null?" · 超出预览限制":" · 位图，需人工核对"),preview,List.of());
            } finally { reader.dispose(); }
        }
    }

    private static Result table(Workbook book) throws IOException {
        try(book) {
            var fmt=new DataFormatter(Locale.ROOT);
            var items=new ArrayList<Item>();
            boolean limited=false;
            for(int i=0;i<Math.min(32,book.getNumberOfSheets());i++) {
                Sheet sheet=book.getSheetAt(i);
                if(book.isSheetHidden(i)||book.isSheetVeryHidden(i)) {limited=true;continue;}
                int name=-1,spec=-1,qty=-1;
                for(Row row:sheet) {
                    if(row.getRowNum()>=1000 || items.size()>=1000){limited=true;break;}
                    if(row.getZeroHeight()) {limited=true;continue;}
                    int n=-1,s=-1,q=-1;
                    for(Cell cell:row) {
                        String title=fmt.formatCellValue(cell).replaceAll("\\s+","");
                        if(title.matches("(?i)name|description|part|material|品名|(?:材料|物料|构件|零件)?名称")) n=cell.getColumnIndex();
                        if(title.matches("(?i)spec|size|profile|规格|规格型号|型号|尺寸")) s=cell.getColumnIndex();
                        if(title.matches("(?i)qty|quantity|pcs|数量|件数|用量|数量[（(]件[)）]")) q=cell.getColumnIndex();
                    }
                    if(n>=0 && q>=0) {name=n;spec=s;qty=q;continue;}
                    if(name<0) continue;
                    String part=fmt.formatCellValue(row.getCell(name)).trim();
                    if(part.isBlank() || part.matches(".*[总合小]计.*")) continue;
                    String size=spec<0?"":fmt.formatCellValue(row.getCell(spec));
                    Cell count=row.getCell(qty);
                    String number=count!=null && count.getCellType()==CellType.FORMULA?"待复核":fmt.formatCellValue(count);
                    items.add(new Item(sheet.getSheetName()+"/"+(row.getRowNum()+1),part,size,number));
                }
            }
            return new Result("Excel",book.getNumberOfSheets()+" 张表 · "+items.size()+" 行候选"+
                    (limited || book.getNumberOfSheets()>32?" · 含跳过内容":""),null,items);
        }
    }
}
