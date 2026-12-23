using System.ComponentModel;
using System.IO;
using System.Text.Json;
using System.Windows;
using System.Windows.Controls;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void DrawModelReview(ModelsWindow w,string screen,string? output)
    {
        var root=(FrameworkElement)w.Content;
        foreach(var (width,height) in new[]{(662,455),(935,700)})
        {
            root.Measure(new Size(width,height));
            root.Arrange(new Rect(0,0,width,height));
            root.UpdateLayout();
            Check(!w.IsLoaded && !w.IsVisible && w.Review.Visibility==Visibility.Visible &&
                !w.ModelView.IsEnabled, "model review is modal and remains offscreen");
            foreach(var part in new FrameworkElement[]{w.Proceed,w.GoBack,w.ReviewScroll,w.ReviewTitle})
            {
                var p=part.TranslatePoint(new Point(),root);
                Check(part.IsEnabled && p.X>=0 && p.Y>=0 && p.X+part.ActualWidth<=width &&
                    p.Y+part.ActualHeight<=height && part.ActualHeight>20,screen+" "+part.Name+" fits");
            }
            SaveScreen(root,width,height,"models-"+screen,output);
        }
    }

    static void CheckModelReview(TrinityClient client,string? output)
    {
        var scratch=Directory.CreateTempSubdirectory("trinity-review-");
        try
        {
            var library=new ModelLibrary(scratch.FullName);
            var offer=ModelDownloads.Catalog.Last();
            string part=Path.Combine(scratch.FullName,".trinity-"+offer.Hash+".part");
            File.WriteAllBytes(part,new byte[1024]);
            File.WriteAllText(part+".json",JsonSerializer.Serialize(offer));
            var window=new ModelsWindow(client,library);
            var installed=new InstalledModel(offer.Name,offer.FileName,offer.Hash,offer.Size,true,offer.Source,offer.Terms);
            window.DisplayInventory([installed],[offer],22_000_000_000);
            DrawModels(window,"extra",output);
            Button Discard()=>Buttons(window.PausedList).Single(b=>Equals(b.Content,"Discard") && b.Visibility==Visibility.Visible);
            Check(Discard().IsEnabled && Buttons(window.PausedList).All(b=>b.Visibility!=Visibility.Visible ||
                b.Content?.ToString() is not ("Resume" or "Use" or "Remove" or "Verify")),
                "an installed model's extra partial is visible without unsafe or duplicate actions");
            Pump(async () =>
            {
                using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(10));
                Click(Discard());
                Check(window.ReviewText.Text.Contains("installed model"),"explain which copy is being removed");
                DrawModelReview(window,"discard",output);
                Click(window.GoBack);
                await Task.Yield();
                Check(new FileInfo(part).Length==1024 && window.ModelView.IsEnabled,"decline preserves progress");
                Click(Discard());
                using(var writer=File.OpenWrite(part))writer.SetLength(4096);
                Click(window.Proceed);
                while(!window.Status.Text.Contains("changed") || !window.Body.IsEnabled)await Task.Delay(10,timeout.Token);
                Check(new FileInfo(part).Length==4096 && File.Exists(part+".json"),"stale choice protects new bytes");
                Check(window.Empty.Visibility==Visibility.Collapsed && window.PausedList.Items.Count==1,
                    "paused downloads keep their own library view");
                DrawModels(window,"changed",output);
                Click(Discard());
                Check(window.ReviewText.Text.Contains($"{4.096:0.#} KB"),"confirm actual progress after refresh");
                Click(window.Proceed);
                while(File.Exists(part) || !window.Body.IsEnabled)await Task.Delay(10,timeout.Token);
                Check(!File.Exists(part+".json") && window.ResumeSection.Visibility==Visibility.Collapsed,
                    "confirmed discard removes exactly the test partial");
            });

            var taskWindow=new ModelsWindow(client,library);
            bool closed=false;
            taskWindow.Closed+=(_,_)=>closed=true;
            void AskClose()
            {
                var closing=new CancelEventArgs();
                taskWindow.OnClose(taskWindow,closing);
                Check(closing.Cancel && taskWindow.Review.Visibility==Visibility.Visible,"review before interrupting");
            }
            Pump(async () =>
            {
                var finish=new TaskCompletionSource<string>(TaskCreationOptions.RunContinuationsAsynchronously);
                var first=taskWindow.Run("Checking",(_,_)=>finish.Task,reload:false);
                AskClose();
                DrawModelReview(taskWindow,"close-before-completion",output);
                finish.SetResult("Complete");
                await first;
                Check(taskWindow.Review.Visibility==Visibility.Collapsed && taskWindow.Status.Text=="Complete",
                    "completion dismisses an obsolete decision");
                await taskWindow.Run("Next",(_,_)=>Task.FromResult("Next complete"),reload:false);
                Check(!closed && taskWindow.IsEnabled && taskWindow.Status.Text=="Next complete","later operation stays open");
                var last=taskWindow.Run("Downloading",async (_,ct)=>
                {
                    await Task.Delay(TimeSpan.FromSeconds(8),ct);
                    throw new Exception("Expected cancellation");
                },transfer:true,reload:false);
                AskClose();
                DrawModelReview(taskWindow,"pause",output);
                Click(taskWindow.GoBack);
                await Task.Yield();
                Check(!last.IsCompleted && taskWindow.CancelButton.IsEnabled,"keep working");
                AskClose();
                Click(taskWindow.Proceed);
                await last;
                Check(taskWindow.Status.Text.Contains("paused") && closed,"pause and close only the chosen operation");
            });
            Console.WriteLine("Passed changed download, duplicate partial, discard, keep working, pending close and pause.");
        }
        finally{scratch.Delete(true);}
    }
}
