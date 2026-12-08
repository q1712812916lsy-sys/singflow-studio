package studio.singflow;

import static studio.singflow.Models.*;

public final class ImageRegions {
    private ImageRegions(){}
    public record Pixels(int x,int y,int width,int height,int sourceWidth,int sourceHeight){}
    public record Center(int x,int y){}
    public static Pixels pixels(VisualRegion r,Asset source){
        if(source==null||!source.kind().equals("image")||!source.id().equals(r.assetId()))throw StudioException.bad("角色标记必须对应当前共同图片，替换图片后请重新标记");
        if(!Double.isFinite(r.x())||!Double.isFinite(r.y())||!Double.isFinite(r.width())||!Double.isFinite(r.height())||r.x()<0||r.y()<0||r.width()<=0||r.height()<=0||r.x()+r.width()>1.000001||r.y()+r.height()>1.000001)throw StudioException.bad("角色标记超出图片范围，请重新框选");
        int x=(int)Math.floor(r.x()*source.width()),y=(int)Math.floor(r.y()*source.height());
        int right=Math.min(source.width(),(int)Math.ceil((r.x()+r.width())*source.width()));
        int bottom=Math.min(source.height(),(int)Math.ceil((r.y()+r.height())*source.height()));
        if(right-x<4||bottom-y<4)throw StudioException.bad("角色标记过小，请框住清楚的脸部区域");
        return new Pixels(x,y,right-x,bottom-y,source.width(),source.height());
    }
    public static Center center(Pixels p){return new Center(p.x()+p.width()/2,p.y()+p.height()/2);}
    public static double overlap(VisualRegion a,VisualRegion b){
        if(!a.assetId().equals(b.assetId()))return 0;
        double intersection=Math.max(0,Math.min(a.x()+a.width(),b.x()+b.width())-Math.max(a.x(),b.x()))*Math.max(0,Math.min(a.y()+a.height(),b.y()+b.height())-Math.max(a.y(),b.y()));
        return intersection/(a.width()*a.height()+b.width()*b.height()-intersection);
    }
}
