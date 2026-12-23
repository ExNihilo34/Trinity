using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestComposition(TrinityClient client,string? output){
        var w=new MainWindow(client,true);
        foreach(int target in new[]{1,2,3}){
            w.LoadDraft(target);
            Check(w.SourceEditor.Focusable && (target==1
                ? w.SourceEditor==w.Prompt && w.PromptBlock.Visibility==Visibility.Visible
                : w.SourceEditor==w.Treatment && w.VideoChoices.Visibility==Visibility.Visible),
                "native source leads to a visible editing control");
        }
        w.Renderer.SelectedIndex=1;
        Check(w.SourceEditor==w.Prompt && w.PromptBlock.Visibility==Visibility.Visible,
            "service video leads to the prompt");
        w.LoadDraft(1);
        var job=new Job(new string('d',32),"image-to-image","native","completed","Done",
            "Compare two compositions",576,912,111,true);
        var original=Fixture();
        var edited=Fixture(true);
        static BitmapSource Portrait(BitmapSource source){
            var picture=new TransformedBitmap(source,new RotateTransform(90));
            picture.Freeze();
            return picture;
        }
        static bool Near(double a,double b)=>Math.Abs(a-b)<2;
        Rect ImageBounds(Image image){
            var corner=image.TranslatePoint(new Point(0,0),w.CanvasHost);
            var size=image.RenderSize;
            double ratio=image.Source.Width/image.Source.Height;
            Check(Near(size.Width,ratio*size.Height),"image aspect ratio preserved");
            return new Rect(corner,size);
        }
        void Inspect(int width,int height,int percent,string name){
            w.Comparison.Value=percent;
            Draw(w,width,height,name,output);
            var area=Rect.Union(ImageBounds(w.Original),ImageBounds(w.Output));
            var frame=w.ReferenceFrame;
            var origin=frame.TranslatePoint(new Point(0,0),w.CanvasHost);
            Check(area.Width>0 && area.Height>0 && Near(origin.X,area.X) && Near(origin.Y,area.Y) &&
                Near(frame.ActualWidth,area.Width) && Near(frame.ActualHeight,area.Height),
                "comparison spans both pictures at "+width);
            double expected=area.Left+area.Width*percent/100;
            var line=w.SplitLine.TranslatePoint(new Point(0,0),w.CanvasHost);
            Check(Near(line.X,expected) && Near(line.Y,area.Top) &&
                Near(w.SplitLine.ActualHeight,area.Height) && Near(frame.Clip.Bounds.Width,area.Width*percent/100),
                "divider and clip track the visible pictures at "+width);
            Check(Math.Abs(w.SplitPercent(expected)-percent)<1 && w.SplitPercent(-1)==0 &&
                w.SplitPercent(w.CanvasHost.ActualWidth+1)==100,"drag maps to slider units at "+width);
        }

        w.Present(job,Portrait(edited),Portrait(original));
        Inspect(3440,1370,25,"composition-portrait");
        Check(w.ReferenceFrame.ActualWidth<w.CanvasHost.ActualWidth/2,"exclude empty ultrawide gutters");
        Slider.IncreaseSmall.Execute(null,w.Comparison);
        Check(w.Comparison.Value==26 && Near(w.ReferenceFrame.Clip.Bounds.Width,w.ReferenceFrame.ActualWidth*.26),
            "keyboard slider command updates the comparison");
        Inspect(895,580,75,"composition-portrait");
        w.Present(job,Portrait(edited),original);
        Inspect(1360,860,50,"composition-mixed");
        w.Comparison.Value=100;
        Check(w.SplitLine.Visibility==Visibility.Collapsed &&
            Near(w.ReferenceFrame.Clip.Bounds.Width,w.ReferenceFrame.ActualWidth),"full original");
        w.Comparison.Value=0;
        Check(w.ReferenceFrame.Visibility==Visibility.Collapsed && w.ReferenceFrame.Clip==null,"full edit");
        Console.WriteLine("Passed comparison alignment, pointer mapping, keyboard steps, source focus targets and resizing.");
    }
}
