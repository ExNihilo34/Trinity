using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media.Imaging;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestFraming(TrinityClient client,string? output,bool media)
    {
        var temp=Directory.CreateTempSubdirectory("trinity-framing-");
        try
        {
            var library=new MediaLibrary(temp.FullName,Path.Combine(temp.FullName,"notes.json"));
            var w=new MainWindow(client,true,library);
            var modes=w.Modes.Children.OfType<Button>().ToArray();
            Click(modes[1]);
            w.NativeHealth(media,false,null);
            Pump(w.PreviewFraming);
            Check(w.Status.Text.Contains("Choose a source picture") && w.FrameBox.Visibility==Visibility.Visible,
                "framing asks for source first");
            string path=Path.Combine(temp.FullName,"tide.png");
            File.Copy(Path.Combine(AppContext.BaseDirectory,"fixtures/Trinity-PC-v1.0.0-preview.1-create.png"),path);
            Pump(()=>w.OpenSource(path,1));
            var original=w.Output.Source;
            Check(original!=null && w.Prompt.Text=="" && !w.Generate.IsEnabled && w.ProofButton.IsEnabled,
                "source framing independent of model and prompt");
            w.Pixels.SelectedIndex=w.Pixels.Items.Count-1;
            w.CustomWidth.Text="999";w.CustomHeight.Text="512";
            Pump(w.PreviewFraming);
            Check(w.Output.Source==original && w.Status.Text.Contains("multiples of 8"),"invalid size preserves source preview");
            if(!media)return;
            w.Pixels.SelectedIndex=1;
            int jobs=w.History.Items.Count;
            void Preview(bool fit)
            {
                w.Fit.IsChecked=fit;
                Check(w.Output.Source==original && w.FramingBadge.Visibility==Visibility.Collapsed,"proof reset before changing fit");
                Pump(async ()=>{
                    Click(w.ProofButton);
                    using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(40));
                    while(w.BusyScreen.Visibility==Visibility.Visible)await Task.Delay(10,timeout.Token);
                });
                Check(w.Output.Source is BitmapSource { PixelWidth:512,PixelHeight:320 } &&
                    w.FramingSize.Text=="512 × 320" && w.FramingBadge.Visibility==Visibility.Visible &&
                    !w.Save.IsEnabled && w.DraftButton.Visibility==Visibility.Visible && w.History.Items.Count==jobs &&
                    w.CompareBar.Visibility==Visibility.Collapsed,"actual source framing preview only. "+w.Status.Text);
                string state=fit?"fit":"crop";
                Draw(w,1360,860,state,output);
                Draw(w,895,580,state,output);
                w.ProofButton.BringIntoView();
                Draw(w,895,580,state+"-options",output);
                w.Scroll.ScrollToTop();
                Check(w.Summary.Text.Contains(fit?"Fit whole picture":"Crop to fill"),"framing mode identified");
            }
            Preview(false);
            Preview(true);
            Click(w.DraftButton);
            Check(w.Output.Source==original && w.FramingBadge.Visibility==Visibility.Collapsed,"unmodified original is still available");
            w.Pixels.SelectedIndex=w.Pixels.Items.Count-1;
            w.CustomWidth.Text="912";w.CustomHeight.Text="576";
            Pump(w.PreviewFraming);
            Check(w.Output.Source is BitmapSource { PixelWidth:912, PixelHeight:576 },"model padding excluded");
            w.CustomHeight.Text="512";
            Check(w.Output.Source==original && !w.Save.IsEnabled,"size invalidates framing");
            Pump(async ()=>{
                var pending=w.PreviewFraming();
                Check(w.ActionText.Text=="Cancel preview","preview can be stopped independently");
                Click(w.Generate);
                await pending;
                Check(w.Status.Text.Contains("cancelled") && w.Output.Source==original && w.Form.IsEnabled,
                    "cancel leaves the source and draft intact");
            });
            File.SetLastWriteTimeUtc(path,DateTime.UtcNow.AddDays(-1));
            Pump(w.PreviewFraming);
            Check(w.Status.Text.Contains("changed") && w.Output.Source==original,"modified input rejected");
            Click(modes[2]);
            w.Treatment.SelectedIndex=2;
            w.Fit.IsChecked=true;
            Check(w.FramingHint.Text.Contains("trim"),"camera zoom may still crop a fitted frame");
            w.Treatment.SelectedIndex=4;
            Check(!w.FramingHint.Text.Contains("trim"),"stationary camera retains the fitted area");
            Check(!Directory.Exists(library.OutputFolder) || !Directory.EnumerateFiles(library.OutputFolder).Any(),
                "preview never creates saved media");
            Console.WriteLine("Passed native framing without AI, crop, fit, reset, prompt independence, cancellation and changed files.");
        }
        finally{temp.Delete(true);}
    }
}
