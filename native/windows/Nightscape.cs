using System.Windows;
using System.Windows.Media;

namespace TrinityNative;

// A single reusable, resolution-independent drawing. No bitmap assets, timers or per-frame work.
internal static class Nightscape
{
    public static readonly ImageSource Scene=Draw();
    static ImageSource Draw(){
        var sky=new DrawingGroup();
        var rng=new Random(397);
        using(var dc=sky.Open()){
            Color Col(string hex)=>(Color)ColorConverter.ConvertFromString("#"+hex);
            SolidColorBrush Ink(string hex)=>new(Col(hex));
            LinearGradientBrush Ramp(string top,string bottom)=>new(Col(top),Col(bottom),90);
            void Shape(Brush fill,params Point[] pts){
                var path=new StreamGeometry();
                using(var s=path.Open()){
                    s.BeginFigure(pts[0],true,true);
                    s.PolyLineTo(pts[1..],true,false);
                }
                dc.DrawGeometry(fill,null,path);
            }
            void Glow(double x,double y,double rx,double ry,string light,string edge){
                dc.DrawEllipse(new RadialGradientBrush(Col(light),Col(edge)),null,new Point(x,y),rx,ry);
            }
            dc.PushClip(new RectangleGeometry(new Rect(0,0,1100,780)));
            var background=Ramp("050D22","63C9ED");
            background.GradientStops.Add(new GradientStop(Col("123965"),.56));
            background.GradientStops.Add(new GradientStop(Col("3079BB"),.85));
            dc.DrawRectangle(background,null,new Rect(0,0,1100,580));
            Glow(723,490,550,390,"7650DDEC","0031B9EE");
            Glow(105,440,405,365,"603C49DC","003E56FF");
            // Thin translucent curtains of northern light.
            var wave=new StreamGeometry();
            using(var g=wave.Open()){
                g.BeginFigure(new(0,12),true,true);
                g.BezierTo(new(330,40),new(346,270),new(780,94),true,true);
                g.BezierTo(new(940,30),new(1050,35),new(1100,53),true,true);
                g.LineTo(new(1100,188),true,true);
                g.BezierTo(new(825,76),new(694,311),new(435,190),true,true);
                g.BezierTo(new(220,86),new(90,93),new(0,190),true,true);
            }
            dc.DrawGeometry(Ramp("0024EFF2","3357FFF5"),null,wave);
            for(int i=0;i<680;i++){
                double x=rng.Next(1100),y=rng.Next(500),r=rng.NextDouble();
                dc.DrawEllipse(Ink(i%4==0?"AFF8FFFF":"89B4E6FF"),null,new(x,y),.3+r*r,.3+r*r);
                if(i%57==0){
                    Glow(x,y,10,10,"AC6AC8FF","006FCEFF");
                    Shape(Ink("D8F6FF"),new(x,y-5),new(x+.8,y-1),new(x+4,y),new(x+.8,y+1),
                        new(x,y+5),new(x-.8,y+1),new(x-4,y),new(x-.8,y-1));
                }
            }
            Glow(816,256,186,186,"8044E4FF","0025C1FF");
            Glow(816,256,82,82,"B7BCFFFF","00B3EFFF");
            dc.DrawEllipse(Ramp("F2FFFF","85DCFF"),null,new(816,256),42,42);
            dc.DrawEllipse(null,new Pen(Ink("507ADFFF"),1.2),new(816,256),49,49);
            // Broken crest lines have two scales of irregularity. Moonlit facets face the lake.
            void Mountains(int height,int rise,string dark,string light,double phase){
                List<Point> ridge=[];
                for(int x=-6;x<=1110;x+=6){
                    double y=height-Math.Pow(Math.Abs(x-550)/550d,1.42)*rise+
                        Math.Sin(x*.025+phase)*20+Math.Cos(x*.048-phase)*8+Math.Sin(x*.14+phase)*4+rng.Next(-6,6);
                    ridge.Add(new Point(x,y));
                }
                Shape(Ramp(dark,"0F274A"),[..ridge,new(1110,582),new(-6,582)]);
                for(int i=3;i<ridge.Count-3;i++){
                    var top=ridge[i];
                    int side=top.X>550?-1:1;
                    if(top.Y+5>ridge[i+side].Y)continue;
                    var end=ridge[i+side*2];
                    Shape(Ink(light),top,ridge[i+side],end,new(top.X+side*rng.Next(18,66),top.Y+rng.Next(34,77)),
                        new(end.X,top.Y+21));
                }
            }
            Mountains(512,178,"3478A9","587ACEE7",1);
            Mountains(552,265,"164D80","525AB9EC",3.7);
            Mountains(583,210,"0A2852","402D8ABE",7.3);
            dc.DrawRectangle(Ramp("226899","051329"),null,new Rect(0,578,1100,202));
            Glow(735,582,195,111,"6096EAFF","004A9BD4");
            for(int i=0;i<245;i++){
                double y=rng.Next(579,780),x=rng.Next(1100);
                var color=Math.Abs(x-766)<47 && y<705?"9796EFFF":"3A77D1FF";
                dc.DrawRectangle(Ink(color),null,new Rect(x,y,rng.Next(2,38),rng.NextDouble()*1.6+.3));
            }
            void Coast(bool right,double bottom,double reach,string tone){
                if(right)dc.PushTransform(new MatrixTransform(-1,0,0,1,1100,0));
                var fill=Ink(tone);
                var line=new List<Point>();
                for(int x=0;x<reach;x+=5){
                    double f=x/reach;
                    double y=bottom-172*(1-f)*(1-f)-6*Math.Sin(x*.045)+rng.Next(5)-6;
                    line.Add(new(x,y));
                    double h=(rng.Next(5,70)*(1-f)+5);
                    for(int n=0;n<3;n++){
                        double row=y-h+n*h*.26,b=row+h*.53,w=h*(.08+n*.034);
                        Shape(fill,new(x,row),new(x-w,b),new(x+w,b));
                    }
                }
                Shape(fill,[..line,new(reach,bottom+2),new(0,bottom+32)]);
                if(right)dc.Pop();
            }
            Coast(false,588,456,"091E3A");Coast(true,587,320,"0A2240");
            Coast(true,646,248,"061629");Coast(false,680,281,"041229");
            Glow(545,326,305,245,"C6051129","00051129");
            dc.Pop();
        }
        var image=new DrawingImage(sky);
        image.Freeze();
        return image;
    }
}
