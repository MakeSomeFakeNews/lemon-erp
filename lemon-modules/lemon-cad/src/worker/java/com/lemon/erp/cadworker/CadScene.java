package com.lemon.erp.cadworker;

import com.aspose.cad.fileformats.cad.cadobjects.*;
import com.aspose.cad.fileformats.cad.cadobjects.attentities.CadAttrib;
import com.aspose.cad.fileformats.cad.cadtables.CadLayerTable;
import java.awt.geom.AffineTransform;
import java.util.*;

/** Layout geometry only. No drawing primitive creates a reviewed material. */
final class CadScene {
    record Style(String layer, int aci, Integer rgb, String pattern) {}
    record Text(double x,double y,double h,double angle,int align,int vertical,double width,int style,String value) {}
    record View(double x,double y,double w,double h,double cx,double cy,double scale,
                double twist,List<String> frozen,double[] clip) {}
    record Raster(String id,double[] corners) {}
    public final List<Style> styles=new ArrayList<>();
    public final List<double[]> arcs=new ArrayList<>();
    public final List<Text> texts=new ArrayList<>();
    public final List<double[]> solids=new ArrayList<>();
    public final List<View> views=new ArrayList<>();
    public final List<Raster> images=new ArrayList<>();
    private final Map<Style,Integer> indices=new HashMap<>();
    private final Map<String,CadLayerTable> layers;
    private final Map<String,CadEntityBase> objects=new HashMap<>();
    private final List<double[]> lines;
    private int current;
    CadScene(Map<String,CadLayerTable> layers, List<double[]> lines, CadBlockEntity layout) {
        this.layers=layers;
        this.lines=lines;
        for (var e:layout.getEntities()) objects.put(e.getObjectHandle(),e);
    }

    static double[] point(AffineTransform tx, Cad2DPoint p) {
        double[] xy={p.getX(),p.getY()};
        tx.transform(xy,0,xy,0,1);
        return xy;
    }
    int style(CadEntityBase e,int parent) {
        String layer=e.getLayerName();
        Style inherited=parent<0?null:styles.get(parent);
        if (inherited!=null && "0".equals(layer)) layer=inherited.layer();
        var table=layer==null?null:layers.get(layer);
        int aci=e.getColorId();
        Integer rgb=e.getColorValue();
        if (aci==0 && inherited!=null) {
            aci=inherited.aci();
            rgb=inherited.rgb();
        } else if (aci==256 || aci==0) {
            aci=table==null?7:table.getColorId();
            if (rgb==null && table!=null) rgb=table.getAttribute420();
        }
        if (table!=null && ((table.getFlags()&1)!=0 || table.getColorId()<0)) aci=-1;
        String type=e.getLineTypeName();
        if (table!=null && (type==null || type.equalsIgnoreCase("bylayer"))) type=table.getLineTypeName();
        var s=new Style(table==null?null:table.getObjectHandle(),aci,rgb,type);
        current=indices.computeIfAbsent(s,key->{styles.add(key);return styles.size()-1;});
        return current;
    }

    private static double snap(double n) { return Math.rint(n*1e6)/1e6; }

    void line(double[] a,double[] b) {
        if(a[0]==b[0] && a[1]==b[1]) return;
        if(lines.size()>=260000) throw new IllegalArgumentException("Too many segments");
        lines.add(new double[]{snap(a[0]),snap(a[1]),snap(b[0]),snap(b[1]),current});
    }

    void arc(AffineTransform tx,CadCircle circle,double start,double end) {
        var center=point(tx,circle.getCenterPoint());
        double r=circle.getRadius();
        if (!(r>0)) return;
        arcs.add(new double[]{current,center[0],center[1],r*tx.getScaleX(),r*tx.getShearY(),
                r*tx.getShearX(),r*tx.getScaleY(),Math.toRadians(start),Math.toRadians(end)});
    }

    void multiline(AffineTransform tx,CadMText m) {
        var d=m.getDirectionVector();
        double angle=d!=null && Math.hypot(d.getX(),d.getY())>1e-8?Math.atan2(d.getY(),d.getX()):m.getRotationAngleRad();
        text(tx,m.getInsertionPoint(),m.getFullClearText(),m.getInitialTextHeight(),angle,(m.getAttachmentPoint()-1)%3,3-(m.getAttachmentPoint()-1)/3,1);
    }

    void edge(AffineTransform tx,Cad2DPoint a,Cad2DPoint b,double bulge,boolean dimension) {
        double[] last=point(tx,a);
        if(!Double.isFinite(bulge) || Math.abs(bulge)<1e-7) {
            line(last,point(tx,b));
            return;
        }
        double dx=b.getX()-a.getX(),dy=b.getY()-a.getY();
        double factor=(1-bulge*bulge)/(4*bulge);
        double x=a.getX()+dx/2-dy*factor, y=a.getY()+dy/2+dx*factor;
        double start=Math.atan2(a.getY()-y,a.getX()-x), sweep=4*Math.atan(bulge);
        double radius=Math.hypot(a.getX()-x,a.getY()-y);
        int count=Math.max(2,(int)Math.ceil(Math.abs(sweep)*(dimension?2.5:6)));
        for(int k=1;k<=count;k++) {
            double angle=start+sweep*k/count;
            double[] next={x+radius*Math.cos(angle),y+radius*Math.sin(angle)};
            tx.transform(next,0,next,0,1);
            line(last,next);
            last=next;
        }
    }

    void text(AffineTransform tx,Cad2DPoint p,String value,double h,double rotation,int align,int vertical,double width) {
        if (p==null || value==null || value.isBlank()) return;
        var a=point(tx,p);
        var dir=new double[]{Math.cos(rotation),Math.sin(rotation),-Math.sin(rotation),Math.cos(rotation)};
        tx.deltaTransform(dir,0,dir,0,2);
        texts.add(new Text(a[0],a[1],Math.max(0,h)*Math.hypot(dir[2],dir[3]),
                Math.atan2(dir[1],dir[0]),align,vertical,(width>0?width:1)*Math.hypot(dir[0],dir[1])/Math.max(1e-10,Math.hypot(dir[2],dir[3])),current,value.replaceAll("(?i)%%c","Φ").replace("%%d","°").replace("%%p","±")));
    }

    void attribute(AffineTransform tx,CadAttrib a,int owner) {
        if ((a.getAttributeFlags()&1)!=0) return;
        style(a,owner);
        var p=a.getTextJustH()!=0 && a.getAttribAlignmentPoint()!=null?a.getAttribAlignmentPoint():a.getTextStartPoint();
        text(tx,p,a.getDefaultText(),a.getTextHeight(),Math.toRadians(a.getTextRotation()),a.getTextJustH(),a.getTextJustV(),a.getRelativeScale());
    }

    void viewport(CadViewport v,Set<String> warnings) {
        var p=v.getCenterPoint();
        var c=v.getViewCenterPoint();
        var t=v.getViewTargetVector();
        if (p==null || c==null || v.getViewPortId()==1 || v.getStatus()<0 || (v.getViewPortStatus()&0x20000)!=0
                || !(v.getHeight()>0 && v.getWidth()>0 && v.getViewHeight()>0)) return;
        // DWG readers also return the paper-space system viewport with ID 0.
        if(v.getViewPortId()==0 && Math.abs(p.getX()-c.getX())<1e-7 && Math.abs(p.getY()-c.getY())<1e-7
                && Math.abs(v.getHeight()-v.getViewHeight())<1e-7 && (t==null || t.getX()==0 && t.getY()==0)) return;
        var dir=v.getViewDirectionVector();
        if(dir!=null && (Math.hypot(dir.getX(),dir.getY())>1e-7 || dir.getZ()<0) || (v.getViewPortStatus()&1)!=0) {
            warnings.add("含倾斜或透视视口，请对照 DWG 核查三维投影");
            return;
        }
        double angle=Math.toRadians(v.getTwistAngle());
        double cos=Math.cos(angle),sin=Math.sin(angle);
        double cx=(t==null?0:t.getX())+cos*c.getX()+sin*c.getY();
        double cy=(t==null?0:t.getY())-sin*c.getX()+cos*c.getY();
        double[] clip=null;
        if(v.getViewportClippingObjectId()!=null) {
            var shape=objects.get(v.getViewportClippingObjectId());
            if(shape instanceof CadCircle circle) {
                clip=new double[]{circle.getCenterPoint().getX(),circle.getCenterPoint().getY(),circle.getRadius()};
            } else if(shape instanceof CadLwPolyline poly && poly.getCoordinates().size()>=3) {
                clip=new double[poly.getCoordinates().size()*2];
                int i=0;
                for(var pt:poly.getCoordinates()) {clip[i++]=pt.getX();clip[i++]=pt.getY();}
            } else warnings.add("部分视口使用矩形近似裁剪");
        }
        views.add(new View(p.getX(),p.getY(),v.getWidth(),v.getHeight(),cx,cy,v.getHeight()/v.getViewHeight(),
                angle,v.getFrozenLayerObjectIdList()==null?List.of():new ArrayList<>(v.getFrozenLayerObjectIdList()),clip));
    }

    private static double[] polygon(AffineTransform tx,Cad2DPoint... pts) {
        var xy=new double[pts.length*2];
        int k=0;
        for(var p:pts) {
            if(p==null) return null;
            xy[k++]=p.getX();xy[k++]=p.getY();
        }
        tx.transform(xy,0,xy,0,pts.length);
        return xy;
    }

    void extra(AffineTransform tx,CadEntityBase e,String id) {
        if(e instanceof CadSolid s) {
            double[] pts=polygon(tx,s.getFirstCorner(),s.getSecondCorner(),s.getFourthCorner(),s.getThirdCorner());
            if(pts!=null) solids.add(new double[]{current,pts[0],pts[1],pts[2],pts[3],pts[4],pts[5],pts[6],pts[7]});
        } else if(e instanceof CadOle2Frame f) {
            var pts=polygon(tx,f.getUpperLeftCorner(),f.getUpperRightCorner(),f.getLowerLeftCorner());
            if(pts!=null) images.add(new Raster(id,pts));
        } else if(e instanceof CadMLeader ml && ml.getContextData()!=null) {
            var node=ml.getContextData().getLeaderNode();
            if(node==null || node.getLeaderLine()==null) return;
            var pts=node.getLeaderLine().getLeaderPoints();
            if(pts!=null) for(int k=1;k<pts.size();k++) line(point(tx,pts.get(k-1)),point(tx,pts.get(k)));
        } else if(e instanceof CadEllipse ellipse) {
            var c=ellipse.getCenterPoint();
            var axis=ellipse.getMajorEndPoint();
            if(axis==null || c==null) return;
            double start=ellipse.getStartAngle(), end=ellipse.getEndAngle();
            if(end<=start) end+=Math.PI*2;
            double[] last=null;
            for(int k=0;k<=48;k++) {
                double a=start+(end-start)*k/48;
                double u=Math.cos(a),v=Math.sin(a)*ellipse.getAxisRatio();
                double[] xy={c.getX()+axis.getX()*u-axis.getY()*v,c.getY()+axis.getY()*u+axis.getX()*v};
                tx.transform(xy,0,xy,0,1);
                if(last!=null) line(last,xy);
                last=xy;
            }
        } else if(e instanceof CadSpline spline) spline(tx,spline);
    }

    // Rational B-splines, evaluated in homogeneous coordinates using de Boor's algorithm.
    private void spline(AffineTransform tx,CadSpline s) {
        var pts=s.getControlPoints();
        var knots=s.getKnotValues();
        var weights=s.getWeightParams();
        int d=s.getCurveDegree()>0?s.getCurveDegree():s.getDegree();
        if(pts==null || knots==null || d<1 || d>12 || pts.size()<=d || knots.size()<pts.size()+d+1) return;
        double[] last=null;
        double[][] work=new double[d+1][3];
        for(int i=d;i<pts.size();i++) {
            double a=knots.get(i),b=knots.get(i+1);
            if(b<=a) continue;
            for(int j=0;j<=6;j++) {
                double t=a+(b-a)*j/6;
                for(int k=0;k<=d;k++) {
                    int ix=i-d+k;
                    var p=pts.get(ix);
                    double w=weights!=null && weights.size()==pts.size()?weights.get(ix):1;
                    work[k][0]=p.getX()*w; work[k][1]=p.getY()*w; work[k][2]=w;
                }
                for(int r=1;r<=d;r++) for(int k=d;k>=r;k--) {
                    double low=knots.get(i-d+k), high=knots.get(i+1+k-r);
                    double alpha=high==low?0:(t-low)/(high-low);
                    for(int z=0;z<3;z++) work[k][z]=work[k-1][z]*(1-alpha)+work[k][z]*alpha;
                }
                if(work[d][2]==0) continue;
                double[] xy={work[d][0]/work[d][2],work[d][1]/work[d][2]};
                tx.transform(xy,0,xy,0,1);
                if(last!=null && j>0) line(last,xy);
                last=xy;
            }
        }
    }
}
