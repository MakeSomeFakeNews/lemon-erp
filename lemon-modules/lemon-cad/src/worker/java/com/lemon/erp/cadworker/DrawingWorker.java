package com.lemon.erp.cadworker;

import com.aspose.cad.Image;
import com.aspose.cad.fileformats.cad.CadImage;
import com.aspose.cad.fileformats.cad.cadobjects.*;
import com.aspose.cad.fileformats.cad.cadobjects.attentities.CadAttrib;
import tools.jackson.databind.ObjectMapper;

import java.awt.geom.AffineTransform;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;

/** Single drawing per JVM. Nothing except the JSON result may go to stdout. */
public final class DrawingWorker {
    private final Map<String, CadBlockEntity> blocks = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
    private final Set<String> warnings = new LinkedHashSet<>();
    private final Embedded embedded=new Embedded();
    private final Set<String> units=new LinkedHashSet<>();
    private final Set<String> notes=new LinkedHashSet<>();
    private record Frame(String id,String type,String detail,String preview,double x,double y) {}
    private record Link(String source,String target,double distance,String basis) {}
    private record Sheet(String id,double left,double bottom,double right,double top) {
        boolean contains(Part r) { return r.x>=left && r.x<=right && r.y>=bottom && r.y<=top; }
    }
    private final Map<String,List<Sheet>> sheets=new HashMap<>();

    private void sheet(Layout layout,String id,int start,boolean named) {
        double left=Double.MAX_VALUE,bottom=Double.MAX_VALUE,right=-Double.MAX_VALUE,top=-Double.MAX_VALUE;
        for(int k=start;k<layout.lines.size();k++) {
            var line=layout.lines.get(k);
            left=Math.min(left,Math.min(line[0],line[2]));
            bottom=Math.min(bottom,Math.min(line[1],line[3]));
            right=Math.max(right,Math.max(line[0],line[2]));
            top=Math.max(top,Math.max(line[1],line[3]));
        }
        // Unnamed title blocks require all four outer edges, not just an arbitrary bounding box.
        if(!named) {
            int edges=0;
            double eps=Math.max(right-left,top-bottom)*1e-6;
            for(int k=start;k<layout.lines.size();k++) {
                var d=layout.lines.get(k);
                if(Math.abs(d[0]-d[2])>=right-left-eps && Math.abs(d[1]-d[3])<=eps) {
                    if(Math.abs(d[1]-bottom)<=eps) edges|=1;
                    if(Math.abs(d[1]-top)<=eps) edges|=2;
                }
                if(Math.abs(d[1]-d[3])>=top-bottom-eps && Math.abs(d[0]-d[2])<=eps) {
                    if(Math.abs(d[0]-left)<=eps) edges|=4;
                    if(Math.abs(d[0]-right)<=eps) edges|=8;
                }
            }
            if(edges!=15) return;
        }
        if(right>left && top>bottom)
            sheets.computeIfAbsent(layout.name,k->new ArrayList<>()).add(new Sheet(id,left,bottom,right,top));
    }

    private int visited;
    private final Map<String,com.aspose.cad.fileformats.cad.cadtables.CadLayerTable> layers=new HashMap<>();
    private record Layout(String name, List<double[]> lines, List<Object[]> labels, List<Part> rows, Map<String,Integer> blocks, List<Frame> frames, List<Link> links,CadScene scene) {
        Layout(CadBlockEntity root,List<double[]> lines, CadScene scene) { this(root.getName(),lines,new ArrayList<>(),new ArrayList<>(),new TreeMap<>(),new ArrayList<>(),new ArrayList<>(),scene); }
    }
    private record Part(String id, double x, double y, String layer, String raw, String name,
                        String spec, Double count, Double length, boolean excluded) {}

    public static void main(String[] args) throws Exception {
        var out = System.out;
        System.setOut(System.err);
        byte[] bytes = System.in.readNBytes(32 * 1024 * 1024 + 1);
        if (bytes.length > 32 * 1024 * 1024) throw new IOException("DWG too large");
        try (CadImage image = (CadImage) Image.load(new ByteArrayInputStream(bytes))) {
            var worker=new DrawingWorker();
            var result = worker.extract(image);
            var mapper=new ObjectMapper();
            byte[] bytesOut=mapper.writeValueAsBytes(result);
            if(bytesOut.length>15_000_000) {
                var compact=new ArrayList<Layout>();
                for(Object item:(List<?>)result.get("layouts")) {
                    Layout l=(Layout)item;
                    compact.add(new Layout(l.name,List.of(),l.labels,l.rows,l.blocks,l.frames,l.links,null));
                }
                var warnings=worker.warnings;
                warnings.add("图形数据超出预览限制，仅显示标注，请下载原图核对");
                bytesOut=mapper.writeValueAsBytes(Map.of("layouts",compact,"warnings",warnings,
                        "unit",result.get("unit"),"notes",result.get("notes")));
            }
            out.write(bytesOut);
            out.flush();
        }
    }

    private Map<String,Object> extract(CadImage image) {
        for(String name:image.getLayers().getLayersNames()) layers.put(name,image.getLayers().getLayer(name));
        return extractBlocks(image.getBlockEntities().getValuesTyped());
    }

    Map<String,Object> extractBlocks(Iterable<CadBlockEntity> definitions) {
        for (var b:definitions) blocks.put(b.getName(),b);
        var layouts = new ArrayList<Layout>();
        for (var b : blocks.values()) {
            if (!b.getName().matches("(?i)\\*(model|paper)_space\\d*")) continue;
            var lines=new ArrayList<double[]>();
            Layout layout = new Layout(b,lines,new CadScene(layers,lines,b));
            walk(layout, b, new AffineTransform(), "", 0,-1,false);
            if (!layout.scene.arcs.isEmpty() || !layout.scene.texts.isEmpty() || !layout.scene.solids.isEmpty() || !layout.scene.views.isEmpty() || !layout.lines.isEmpty() || !layout.labels.isEmpty() || !layout.frames.isEmpty()) layouts.add(layout);
        }
        if (layouts.isEmpty()) throw new IllegalArgumentException("No readable layout");
        if(units.size()>1) warnings.add("图纸单位声明冲突，请人工确认尺寸");
        String unit=units.size()==1?units.iterator().next():"";
        for(Layout l:layouts) associate(l,unit);
        return Map.of("layouts",layouts,"warnings",warnings,"unit",unit,"notes",notes);
    }

    private static double[] point(AffineTransform tx, Cad2DPoint p) {
        double[] xy = {p.getX(),p.getY()};
        tx.transform(xy,0,xy,0,1);
        return xy;
    }

    private void line(Layout layout, double[] a, double[] b) {
        layout.scene.line(a,b);
    }

    private void walk(Layout l, CadBlockEntity block, AffineTransform tx, String path, int depth, int owner, boolean visualOnly) {
        if (depth > 18) throw new IllegalArgumentException("Nested blocks");
        for (var e : block.getEntities()) {
            if (++visited > 200000) throw new IllegalArgumentException("Too many entities");
            if (e.getVisible() != 0) continue;
            String id = path + e.getObjectHandle();
            String layer = e.getLayerName();
            int style=l.scene.style(e,owner);
            l.scene.extra(tx,e,id);
            if(e instanceof CadViewport viewport) {
                l.scene.viewport(viewport,warnings);
            } else if (e instanceof CadInsertObject i) {
                String handle=id;
                for(int row=0; row<Math.max(1,i.getRowCount()); row++) {
                    for(int col=0; col<Math.max(1,i.getColumnCount()); col++) {
                        if(row+col>0 && ++visited>200000) throw new IllegalArgumentException("Too many inserts");
                        id=handle+(row+col==0?"":"["+row+","+col+"]");
                        if(!visualOnly) l.blocks.merge(i.getName(),1,Integer::sum);
                        double angle=Math.toRadians(i.getRotationAngle());
                        var atTx=new AffineTransform(tx);
                        atTx.rotate(angle);
                        atTx.translate(col*i.getColumnSpacing(),row*i.getRowSpacing());
                        atTx.rotate(-angle);
                        int start=l.lines.size();
                        CadBlockEntity child = blocks.get(i.getName());
                        if (child != null) {
                            var nested = new AffineTransform(atTx);
                            var origin = i.getInsertionPoint();
                            nested.translate(origin.getX(),origin.getY());
                            nested.rotate(Math.toRadians(i.getRotationAngle()));
                            nested.scale(i.getScaleX(),i.getScaleY());
                            var base = child.getBasePoint();
                            if (base != null) nested.translate(-base.getX(),-base.getY());
                            walk(l,child,nested,id+"/",depth+1,style,visualOnly);
                        } else warnings.add("未解析的外部块 "+id);
                        if(visualOnly) continue;
                        for(var field:i.getChildObjects()) if(field instanceof CadAttrib attr) l.scene.attribute(atTx,attr,style);
                        var attrs = new TreeMap<String,CadAttrib>(String.CASE_INSENSITIVE_ORDER);
                        for (var a : i.getChildObjects()) {
                            if (a instanceof CadAttrib attr && attr.getDefinitionTagString()!=null)
                                attrs.put(attr.getDefinitionTagString().trim(),attr);
                        }
                        boolean named=i.getName().matches("(?i).*(?:图框|横框|竖框|TITLE[ _-]?BLOCK|BORDER|SHEET[ _-]?FRAME).*");
                        if(named || attrs.size()>=2) sheet(l,id,start,named);
                        for (String key : List.of("品名","名称","材料名称","物料名称","构件名称","零件名称","配件","NAME","PART","DESCRIPTION","MATERIAL")) {
                            String name = value(attrs,key);
                            if (name.isBlank()) continue;
                            String spec = value(attrs,"规格","规格型号","型号","尺寸","SPEC","SIZE","PROFILE","如图");
                            String qty = value(attrs,"数量","件数","用量","QTY","QUANTITY","参考");
                            var at = Objects.requireNonNullElse(attrs.get(key).getTextStartPoint(),i.getInsertionPoint());
                            String lengthText=value(attrs,"长度","单长","下料长度","LENGTH","LEN");
                            add(l,atTx,at,id,layer,(name+" "+spec+" "+qty+
                                    (lengthText.isBlank()?"":" L="+lengthText)).trim(),name,spec,quantity(qty),explicitLength(lengthText));
                            break;
                        }
                    }
                }
            } else if (e instanceof CadLine a) {
                line(l,point(tx,a.getFirstPoint()),point(tx,a.getSecondPoint()));
            } else if (e instanceof CadLwPolyline a) {
                var pts = a.getCoordinates();
                var bulges=a.getBugle();
                int edges=(a.getFlag()&1)!=0?pts.size():pts.size()-1;
                for(int k=0;k<edges;k++) {
                    var bulge=bulges!=null && k<bulges.size()?bulges.get(k):null;
                    l.scene.edge(tx,pts.get(k),pts.get((k+1)%pts.size()),bulge==null?0:bulge,visualOnly);
                }
            } else if (e instanceof com.aspose.cad.fileformats.cad.cadobjects.polylines.CadPolylineBase poly) {
                double[] first=null, previous=null;
                for (var child:poly.getChildObjects()) {
                    if (child instanceof com.aspose.cad.fileformats.cad.cadobjects.vertices.CadVertexBase vertex
                            && vertex.getLocationPoint()!=null) {
                        double[] next=point(tx,vertex.getLocationPoint());
                        if (first==null) first=next;
                        if (previous!=null) line(l,previous,next);
                        previous=next;
                    }
                }
                if (first!=null && (poly.getFlag()&1)!=0) line(l,previous,first);
            } else if (e instanceof CadCircle c) {
                double start=0, end=360;
                if (c instanceof CadArc arc) {
                    start=arc.getStartAngle();
                    end=arc.getEndAngle();
                    if (end<start) end+=360;
                }
                l.scene.arc(tx,c,start,end);
            } else if (e instanceof CadText a) {
                var pos=(a.getHorizontalJustification()!=0 || a.getVerticalJustification()!=0) && a.getSecondAlignmentPoint()!=null?a.getSecondAlignmentPoint():a.getFirstAlignment();
                l.scene.text(tx,pos,a.getDefaultValue(),a.getTextHeight(),Math.toRadians(a.getTextRotation()),a.getHorizontalJustification(),a.getVerticalJustification(),a.getScaleX());
                if(!visualOnly) annotation(l,tx,a.getFirstAlignment(),id,layer,clean(a.getDefaultValue()));
            } else if (e instanceof CadMText a) {
                l.scene.multiline(tx,a);
                if(!visualOnly) annotation(l,tx,a.getInsertionPoint(),id,layer,clean(a.getFullClearText()));
            } else if (e instanceof CadMLeader a && a.getContextData()!=null) {
                var data=a.getContextData();
                l.scene.text(tx,data.getTextLocationPoint(),clean(data.getDefaultText()),data.getTextHeight(),data.getTextRotation(),0,2,1);
                if(!visualOnly) annotation(l,tx,data.getTextLocationPoint(),id,layer,clean(data.getDefaultText()));
            } else if (e instanceof CadDimensionBase a) {
                if(visualOnly) continue;
                String text=clean(a.getText());
                if (text.isBlank() || text.equals("<>")) text=Long.toString(Math.round(a.getActualMeasurement()));
                var geometry=a.getBlockName()==null?null:blocks.get(a.getBlockName());
                if(geometry!=null && !geometry.getEntities().isEmpty())
                    walk(l,geometry,tx,id+"/",depth+1,style,true);
                else l.scene.text(tx,a.getMiddleTextLocation(),text,0,0,1,2,1);
                if (text.contains("*") || text.contains("Φ") || COUNT.matcher(text).find())
                    annotation(l,tx,a.getMiddleTextLocation(),id,layer,text);
                else add(l,tx,a.getMiddleTextLocation(),id,layer,text,null,null,null,null);
            } else if (e instanceof CadOle2Frame ole) {
                if(!visualOnly) workbook(l,tx,id,ole);
            }
        }
    }

    private static String clean(String s) {
        return s==null ? "" : s.replace("\\P","\n").replaceAll("(?i)%%c|[øØφ]","Φ").replaceAll("\\\\[a-zA-Z][^;{}]*;","")
                .replaceAll("[{}]","").replaceAll("(?<=\\d)\\s*[×xX*]\\s*(?=\\d)","*").trim();
    }

    private static String value(Map<String,CadAttrib> attrs,String... keys) {
        for (String key:keys) {
            var attr=attrs.get(key);
            if (attr!=null && !clean(attr.getDefaultText()).isBlank()) return clean(attr.getDefaultText());
        }
        return "";
    }

    private static final Pattern PAIR=Pattern.compile("(\\d+)\\s*对[（(]\\s*(\\d+)\\s*件");
    private static final Pattern COUNT=Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([件条根支块个套对张片只]|(?i:pcs?\\b))");
    private static final Pattern NAME=Pattern.compile("[\\u4e00-\\u9fa5]*(?:檩条|斜梁|端梁|次梁|方通|方管|墙板|包边|卡槽|钢板|地板|立柱|扁铁|角钢|圆管|矩形管|钢管|钢筋|钢棒|圆棒|铝板|铁板|槽钢|扁钢|工字钢)");
    private static final String NUM="\\d+(?:\\.\\d+)?";
    private static final Pattern SPEC=Pattern.compile("(?:[A-Za-zΦ]?"+NUM+"(?:\\*"+NUM+"){1,3}|Φ"+NUM+"|"+NUM+"料)");
    private static final Pattern LENGTH=Pattern.compile("("+NUM+")\\s*(毫米|厘米|mm|cm|米|m)(?![a-zA-Z²³])",Pattern.CASE_INSENSITIVE);
    private static final Pattern DEFAULT_UNIT=Pattern.compile("(?:尺寸|标注|单位|units?|dimensions?).{0,16}?(?:以|为|是|[:：=]|in|are)(毫米|厘米|米|mm|cm|m)(?:为单位|计|[。,.，;；]|$)",Pattern.CASE_INSENSITIVE);
    private static final Pattern PLATE=Pattern.compile("("+NUM+")板\\s*("+NUM+")\\*("+NUM+")");
    private static final Pattern MM=Pattern.compile("(?:(?<=\\d)[件条根]\\s+(\\d{3,5})\\b|(\\d{3,5})\\s*\\*\\s*\\d+件)");
    private static final Pattern CUT=Pattern.compile("(?i)(?:下料长(?:度)?|单长|长度|\\bL(?:ENGTH)?)\\s*[:：=]?\\s*("+NUM+")(?![\\d.])");
    private static final Pattern PROCESS=Pattern.compile("焊接|焊缝|倒角|镀锌|喷涂|折弯|钻孔|冲孔|去毛刺|(?i:\\bWELD\\b)");
    private static final Pattern SUPPLIED=Pattern.compile("客户自备|甲供|自供");

    private static Double quantity(String text) {
        var pair=PAIR.matcher(text);
        if (pair.find()) return Double.valueOf(pair.group(2));
        var count=COUNT.matcher(text);
        if (count.find()) return Double.parseDouble(count.group(1)) * ("对".equals(count.group(2))?2:1);
        if (text.matches("\\d+(\\.\\d+)?")) return Double.valueOf(text);
        return null;
    }

    private static Double explicitLength(String text) {
        var match=LENGTH.matcher(text);
        if (!match.find()) return null;
        String prefix=text.substring(0,match.start()).stripTrailing();
        // A sheet thickness or a section size ending in mm is not itself a cut length.
        if ((prefix.endsWith("*") && prefix.chars().filter(c->c=='*').count()!=3) || prefix.endsWith("Φ") || prefix.endsWith("厚") || prefix.endsWith("厚度")) return null;
        if(text.substring(match.end()).stripLeading().startsWith("厚")) return null;
        double value=Double.parseDouble(match.group(1))*scale(unit(match.group(2)));
        return match.find()?null:value;
    }

    private void annotation(Layout l,AffineTransform tx,Cad2DPoint p,String id,String layer,String raw) {
        var name=NAME.matcher(raw);
        var spec=SPEC.matcher(raw);
        String compact=raw.replaceAll("\\s+","");
        var declaration=DEFAULT_UNIT.matcher(compact);
        while(declaration.find()) {
            units.add(unit(declaration.group(1)));
            notes.add(raw);
        }
        var cut=CUT.matcher(raw);
        Double length=null;
        if(!notes.contains(raw)) length=explicitLength(raw);
        if(cut.find()) {
            Double labelled=explicitLength(raw.substring(cut.start()));
            if(labelled!=null) length=labelled;
            cut.reset();
        }

        Double count=COUNT.matcher(raw).find()?quantity(raw):null;
        String part=name.find()?name.group():null;
        var plate=PLATE.matcher(raw);
        String size=spec.find()?spec.group():"";
        if(plate.find()) size=plate.group();
        if(size.contains("*") && raw.substring(raw.indexOf(size)+size.length()).stripLeading().matches("(?s)^[件条根支块个套张片只].*")) {
            size=size.substring(0,size.lastIndexOf('*'));
            if(!size.contains("*")) size="";
        }
        if(part==null && (count!=null || length!=null || cut.find() || !size.isEmpty() || PROCESS.matcher(raw).find())) part="";
        if ((raw.contains("左右各") || raw.contains("各") && raw.contains("分左右")) && count!=null) {
            warnings.add("左右分别计数的标注需要人工核对，未自动填写件数");
            count=null;
        }
        if(raw.contains("+") && !size.isEmpty()) size=raw;
        add(l,tx,p,id,layer,raw,part,size,count,length);
    }

    private static String unit(String s) {
        return switch(s.toLowerCase(Locale.ROOT)) {case "米","m"->"m";case "厘米","cm"->"cm";default->"mm";};
    }
    private static double scale(String unit) {
        return switch(unit) {case "m"->1000;case "cm"->10;default->1;};
    }

    private static void add(Layout l,AffineTransform tx,Cad2DPoint p,String id,String layer,
                            String raw,String name,String spec,Double count,Double length) {
        if (p==null || raw.isBlank()) return;
        var xy=point(tx,p);
        l.labels.add(new Object[]{xy[0],xy[1],raw});
        if (name!=null) l.rows.add(new Part(id,xy[0],xy[1],layer,raw,name,spec,count,length,SUPPLIED.matcher(raw).find() || name.isBlank() && count==null || raw.contains("<>")));
    }

    private static String parent(String id) {
        return id.substring(0,id.lastIndexOf('/')+1);
    }

    private void associate(Layout l,String unit) {
        List<Sheet> borders=sheets.getOrDefault(l.name,List.of());
        // Anchor suggestions stay within the same insert path. No quantities are merged.
        var anchors=l.rows.stream().filter(r->!r.name.isBlank() && !r.raw.contains("<>")).toList();
        for(int i=0;i<l.rows.size();i++) {
            Part r=l.rows.get(i);
            if(!unit.isEmpty() && r.length==null && !r.raw.contains("+")) {
                var mm=MM.matcher(r.raw);
                var cut=CUT.matcher(r.raw);
                String[] dims=r.spec.split("\\*");
                Double length=null;
                if(cut.find() && !r.raw.substring(cut.end()).stripLeading().matches("(?s)^[a-zA-Z英寸].*"))
                    length=Double.parseDouble(cut.group(1))*scale(unit);
                else if(dims.length==4 && dims[3].matches(NUM) && (r.raw.contains("长") || r.count!=null) && !LENGTH.matcher(r.raw).find())
                    length=Double.parseDouble(dims[3])*scale(unit);
                else if(mm.find()) length=Double.parseDouble(mm.group(1)==null?mm.group(2):mm.group(1))*scale(unit);
                if(length!=null) l.rows.set(i,new Part(r.id,r.x,r.y,r.layer,r.raw,r.name,r.spec,r.count,length,r.excluded));
            }
            if(!r.name.isBlank() && !r.raw.contains("<>") || anchors.size()>1000) continue;
            if(borders.size()>1000 || l.rows.size()>10000) continue;
            Sheet owner=null;
            boolean ambiguous=false;
            for(Sheet border:borders) {
                if(!border.contains(r)) continue;
                if(owner!=null) { ambiguous=true; break; }
                owner=border;
            }
            if(ambiguous || !borders.isEmpty() && owner==null) continue;
            Part best=null;
            double first=Double.MAX_VALUE,second=Double.MAX_VALUE;
            for(Part anchor:anchors) {
                if(owner!=null && !owner.id.equals(anchor.id)) continue;
                if(!parent(r.id).equals(parent(anchor.id))) continue;
                double distance=Math.hypot(anchor.x-r.x,anchor.y-r.y);
                if(distance<first) {second=first;first=distance;best=anchor;}
                else second=Math.min(second,distance);
            }
            double limit=l.name.toLowerCase(Locale.ROOT).contains("paper")?150:500/scale(unit);
            if(best!=null && (owner!=null || first<=limit && first*1.25<second))
                l.links.add(new Link(r.id,best.id,Math.round(first*100d)/100d,owner==null?"同层邻近":"同图框"));
        }
    }

    private void workbook(Layout l,AffineTransform tx,String id,CadOle2Frame ole) {
        var result=embedded.read(ole.getBinaryData());
        var at=ole.getUpperLeftCorner();
        double[] xy=at==null?new double[]{0,0}:point(tx,at);
        l.frames.add(new Frame(id,result.type(),result.detail(),result.preview(),xy[0],xy[1]));
        if(at==null || result.items().isEmpty() || result.detail().contains("跳过"))
            warnings.add("嵌入对象 "+id+" · "+result.type()+"，请人工核对");
        if(at==null) return;
        for(var row:result.items()) {
            String raw=row.name()+" "+row.spec()+" "+row.qty();
            add(l,tx,at,id+"/"+row.key(),ole.getLayerName(),raw,row.name(),clean(row.spec()),quantity(row.qty()),null);
        }
    }
}
