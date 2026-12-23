using System.Windows;
using System.Windows.Controls;
using System.Windows.Automation;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    // Deliver a routed key to just this control. No monitor, global focus or keyboard injection.
    sealed class LayoutInput : PresentationSource
    {
        public override Visual RootVisual { get; set; } = null!;
        public override bool IsDisposed => false;
        protected override CompositionTarget GetCompositionTargetCore() => null!;
    }

    static void ResetSplit(Slider slider)
    {
        var key = new KeyEventArgs(Keyboard.PrimaryDevice,new LayoutInput(),0,Key.Space)
            {RoutedEvent=Keyboard.PreviewKeyDownEvent};
        slider.RaiseEvent(key);
        Check(key.Handled && slider.Value==50,"Space centers the comparison");
    }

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
            var handle=w.Grip.TranslatePoint(new Point(15,15),w.CanvasHost);
            var before=w.BeforeBadge.TranslatePoint(new Point(w.BeforeBadge.ActualWidth,0),w.CanvasHost);
            var after=w.AfterBadge.TranslatePoint(new Point(),w.CanvasHost);
            Check(w.Grip.Visibility==Visibility.Visible && Near(handle.X,expected) &&
                Near(handle.Y,area.Top+area.Height/2) && w.BeforeBadge.Visibility==Visibility.Visible &&
                w.AfterBadge.Visibility==Visibility.Visible && before.X<expected && after.X>expected,
                "each badge stays on the correct side and handle is centered at "+width);
            Check(Near(line.X,expected) && Near(line.Y,area.Top) &&
                Near(w.SplitLine.ActualHeight,area.Height) && frame.Clip is { } clip && Near(clip.Bounds.Width,area.Width*percent/100),
                $"divider and clip track the visible pictures at {width}. Line {line} height {w.SplitLine.ActualHeight}, " +
                $"expected X {expected} / area {area} / clip {frame.Clip?.Bounds}");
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
        Check(w.ShowAfter.Content.ToString()=="Show edit" && w.ShowBefore.Content.ToString()=="Show original"
            && AutomationProperties.GetItemStatus(w.ShowAfter)=="Full view","buttons describe endpoints");
        Click(w.ShowBefore);
        Draw(w,1360,860,"compare-original",output);
        Check(w.Comparison.Value==100 && w.SplitOverlay.Visibility==Visibility.Collapsed &&
            AutomationProperties.GetItemStatus(w.ShowBefore)=="Full view","one click reveals original with no overlay");
        Click(w.ShowAfter);
        Draw(w,1360,860,"compare-edit",output);
        Check(w.Comparison.Value==0 && w.SplitOverlay.Visibility==Visibility.Collapsed &&
            AutomationProperties.GetItemStatus(w.ShowBefore)=="","one click reveals edit");
        Slider.MaximizeValue.Execute(null,w.Comparison);
        Check(w.Comparison.Value==100,"End reveals original");
        Slider.MinimizeValue.Execute(null,w.Comparison);
        Check(w.Comparison.Value==0,"Home reveals edit");
        ResetSplit(w.Comparison);
        Inspect(1366,728,50,"compare-even");
        // The original collapses at 0%. Keep the same pointer path across that transition.
        var path=Rect.Union(ImageBounds(w.Original),ImageBounds(w.Output));
        for(int percent=0;percent<=100;percent++){
            double x=path.Left+path.Width*percent/100;
            w.Comparison.Value=w.SplitPercent(x);
            Check(Math.Abs(w.Comparison.Value-percent)<.15,"pointer mapping at "+percent+", got "+w.Comparison.Value);
        }
        CheckComparisonPixels(w,job);
        Console.WriteLine("Passed comparison alignment, pointer mapping, keyboard steps, source focus targets and resizing.");
    }

    static void CheckComparisonPixels(MainWindow w,Job job)
    {
        static BitmapSource Swatch(uint color){
            var image=BitmapSource.Create(64,64,96,96,PixelFormats.Bgra32,null,
                Enumerable.Repeat(color,64*64).ToArray(),64*4);
            image.Freeze();
            return image;
        }
        const uint before=0xFF1A32D3,after=0xFFE97430;
        w.Present(job,Swatch(after),Swatch(before));
        foreach(int percent in new[]{0,50,100}){
            w.Comparison.Value=percent;
            Draw(w,1360,860,"swatches",null);
            var root=(FrameworkElement)w.Content;
            var frame=new RenderTargetBitmap(1360,860,96,96,PixelFormats.Pbgra32);
            frame.Render(root);
            foreach(double fraction in new[]{.25,.75}){
                var at=w.Output.TranslatePoint(new Point(w.Output.ActualWidth*fraction,w.Output.ActualHeight*.5),root);
                var pixel=new uint[1];
                frame.CopyPixels(new Int32Rect((int)at.X,(int)at.Y,1,1),pixel,4,0);
                Check(pixel[0]==(fraction*100<percent?before:after),"visible pixel at "+fraction+" in "+percent+"% comparison");
            }
        }
    }
}
