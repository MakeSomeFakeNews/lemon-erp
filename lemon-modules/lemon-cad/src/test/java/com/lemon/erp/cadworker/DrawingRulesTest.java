package com.lemon.erp.cadworker;

import com.aspose.cad.fileformats.cad.cadobjects.*;
import com.aspose.cad.fileformats.cad.cadobjects.attentities.CadAttrib;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.*;
import static org.junit.jupiter.api.Assertions.*;

/** Independent in-memory CAD entities. No customer file or installed CAD application required. */
class DrawingRulesTest {
    private static CadBlockEntity block(String name,CadEntityBase... entities) {
        var b=new CadBlockEntity();
        b.setName(name);
        b.setBasePoint(new Cad3DPoint(0,0));
        b.setEntities(new ArrayList<>(List.of(entities)));
        return b;
    }

    private static CadText text(String id,String s,double x,double y) {
        var t=new CadText();
        t.setObjectHandle(id);
        t.setDefaultValue(s);
        t.setFirstAlignment(new Cad3DPoint(x,y));
        return t;
    }

    private static CadInsertObject insert(String id,String name,double x,double y,String... fields) {
        var a=new CadInsertObject();
        a.setObjectHandle(id);
        a.setInsertionPoint(new Cad3DPoint(x,y));
        a.setName(name);
        a.setScaleX(1);
        a.setScaleY(1);
        a.setChildObjects(new ArrayList<>());
        for(int i=0;i<fields.length;i+=2) {
            var attr=new CadAttrib();
            attr.setDefinitionTagString(fields[i]);
            attr.setDefaultText(fields[i+1]);
            attr.setTextStartPoint(new Cad3DPoint(x+2,y+2));
            a.getChildObjects().add(attr);
        }
        return a;
    }

    private static JsonNode parse(CadBlockEntity... blocks) {
        var mapper=new ObjectMapper();
        return mapper.readTree(mapper.writeValueAsBytes(new DrawingWorker().extractBlocks(List.of(blocks))));
    }

    @Test void projectTopViewWithoutDuplicatingModelRows() {
        var view=new CadViewport();
        view.setViewPortId((short)2);
        view.setCenterPoint(new Cad3DPoint(10,20));
        view.setWidth(50);
        view.setHeight(20);
        view.setViewHeight(100);
        view.setViewCenterPoint(new Cad3DPoint(4,6));
        view.setViewTargetVector(new Cad3DPoint(30,40));
        var system=new CadViewport();
        system.setViewPortId((short)1);
        var circle=new CadCircle();
        circle.setRadius(4);
        circle.setCenterPoint(new Cad3DPoint(34,46));
        var layouts=parse(block("*Model_Space",circle,text("T","矩形管 25 × 15 x 1.5 L=32 6pcs",34,46)),
                block("*Paper_Space",system,view)).path("layouts");
        assertEquals(1,layouts.get(0).path("rows").size());
        assertEquals(1,layouts.get(0).path("scene").path("arcs").size());
        assertEquals(0,layouts.get(1).path("rows").size());
        var views=layouts.get(1).path("scene").path("views");
        assertEquals(1,views.size());
        assertEquals(34,views.get(0).path("cx").asDouble());
        assertEquals(46,views.get(0).path("cy").asDouble());
        assertEquals(0.2,views.get(0).path("scale").asDouble());
    }

    @Test void unrelatedUnitsAndLengths() {
        for(String unit:List.of("mm","cm","m")) {
            var j=parse(block("*Model_Space",text("U","Units: "+unit,0,0),
                    text("S","矩形管 25 × 15 x 1.5 L=32 6pcs",10,20),
                    text("T","圆管 %%c45×3 2.25米 2根",30,20)));
            assertEquals(unit,j.path("unit").asString());
            var rows=j.at("/layouts/0/rows");
            assertEquals("25*15*1.5",rows.get(0).path("spec").asString());
            assertEquals(6,rows.get(0).path("count").asInt());
            assertEquals(Map.of("mm",32,"cm",320,"m",32000).get(unit).intValue(),rows.get(0).path("length").asInt());
            assertEquals(2250,rows.get(1).path("length").asInt());
            assertEquals("Φ45*3",rows.get(1).path("spec").asString());
        }
    }

    @Test void conflictAndEquidistantAnchorsStayUnresolved() {
        var j=parse(block("*Model_Space",text("A","尺寸单位：厘米",0,0),text("B","单位为毫米",0,1),
                text("C","钢管",0,3),text("D","铝板",10,3),text("E","L=80",5,3)));
        assertEquals("",j.path("unit").asString());
        assertEquals(0,j.at("/layouts/0/links").size());
        assertTrue(j.at("/layouts/0/rows/2/length").isNull());
        assertEquals(2,j.path("notes").size());
    }

    @Test void nestedRotatedArrayAndUnusedDefinition() {
        var array=insert("I","bundle",100,200);
        array.setColumnCount((short)3);
        array.setRowCount((short)2);
        array.setColumnSpacing(40);
        array.setRowSpacing(60);
        array.setRotationAngle(90);
        var nested=insert("J","post",0,0,"Part","brace","Size","36x18","Qty","3 pcs","Len","1.7m");
        var layout=parse(block("*Model_Space",array),block("bundle",nested),block("post"),
                block("unused",text("Z","立柱 9件",1,2))).at("/layouts/0");
        assertEquals(6,layout.path("rows").size());
        assertEquals(6,layout.at("/blocks/post").asInt());
        assertEquals(6,layout.at("/blocks/bundle").asInt());
        var row=layout.at("/rows/1");
        assertEquals(98,row.path("x").asDouble(),1e-6);
        assertEquals(242,row.path("y").asDouble(),1e-6);
        assertEquals(3,row.path("count").asInt());
        assertEquals(1700,row.path("length").asInt());
        assertEquals("36*18",row.path("spec").asString());
        var ids=new HashSet<String>();
        for(var r:layout.path("rows")) assertTrue(ids.add(r.path("id").asString()));
    }

    @Test void anonymousRectanglesPreventCrossSheetLink() {
        var a=new Cad3DPoint(0,0);
        var b=new Cad3DPoint(300,0);
        var c=new Cad3DPoint(300,160);
        var d=new Cad3DPoint(0,160);
        var box=block("arbitrary-17",new CadLine(a,b),new CadLine(b,c),new CadLine(c,d),new CadLine(d,a));
        var space=block("*Paper_Space2",insert("F","arbitrary-17",0,0,"构件名称","主件","件数","2"),
                insert("G","arbitrary-17",305,0,"构件名称","次件","件数","5"),
                text("N","Φ24",299,12),text("O","Φ32",302,12));
        var links=parse(space,box).at("/layouts/0/links");
        assertEquals(1,links.size());
        assertEquals("F",links.get(0).path("target").asString());
        assertEquals("N",links.get(0).path("source").asString());
    }

    @Test void distinguishDimensionsFromLengthsAndRetainLongNotes() {
        var longText=new CadMText();
        longText.setObjectHandle("M");
        longText.setInsertionPoint(new Cad3DPoint(1,1));
        longText.setText("说明".repeat(120)+"\\P图纸尺寸单位为厘米。");
        var j=parse(block("*Paper_Space",longText,text("B","板厚 8mm",0,2),
                text("C","矩形管 60x30x3mm L=1250mm 3件",0,3),
                text("D","钢管 360*7件",1,4),text("E","铝板 250×120×1.5mm",1,5)));
        assertEquals("cm",j.path("unit").asString());
        assertTrue(j.at("/layouts/0/labels/0/2").asString().length()>240);
        var lengths=new HashMap<String,JsonNode>();
        for(var r:j.at("/layouts/0/rows")) lengths.put(r.path("id").asString(),r);
        assertFalse(lengths.containsKey("B"));
        assertEquals(1250,lengths.get("C").path("length").asInt());
        assertEquals(3600,lengths.get("D").path("length").asInt());
        assertEquals("",lengths.get("D").path("spec").asString());
        assertTrue(lengths.get("E").path("length").isNull());
    }
}
