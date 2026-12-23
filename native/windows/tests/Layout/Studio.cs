using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CycleDrafts(TrinityClient client)
    {
        var studio = new MainWindow(client, true);
        var choices = studio.Modes.Children.OfType<Button>().ToArray();
        var random = new Random(281);
        var expected = new (string Prompt, string Seed, string Negative)[4];
        for (int i = 0; i < choices.Length; i++)
        {
            Click(choices[i]);
            expected[i] = ($"Draft {i} — sky over water", (100 + i).ToString(), $"Avoid {i}");
            studio.Prompt.Text = expected[i].Prompt;
            studio.Seed.Text = expected[i].Seed;
            studio.Negative.Text = expected[i].Negative;
        }
        Pump(async () =>
        {
            for (int i = 0; i < 320; i++)
            {
                int chosen = random.Next(4);
                Click(choices[chosen]);
                if ((i & 7) == 0) await Dispatcher.Yield(DispatcherPriority.Background);
                Check(System.Windows.Automation.AutomationProperties.GetItemStatus(choices[chosen]) == "Selected" &&
                    choices.Count(b => System.Windows.Automation.AutomationProperties.GetItemStatus(b) == "Selected") == 1,
                    "exactly one selected workflow");
                var draft = expected[chosen];
                Check(studio.Prompt.Text == draft.Prompt && studio.Seed.Text == draft.Seed &&
                    studio.Negative.Text == draft.Negative, "draft content survives rapid navigation");
                if (i % 5 == 0)
                {
                    studio.Prompt.Text = expected[chosen].Prompt = $"Edited picture {i}";
                    studio.Seed.Text = expected[chosen].Seed = i.ToString();
                }
            }
        });
        Console.WriteLine("Passed 320 rapid workflow selections with draft edits.");
    }

    static void Pump(Func<Task> work){
        var previous=SynchronizationContext.Current;
        try{
            SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext());
            var task=work();
            if(!task.IsCompleted){
                var frame=new DispatcherFrame();
                task.GetAwaiter().OnCompleted(()=>frame.Continue=false);
                Dispatcher.PushFrame(frame);
            }
            task.GetAwaiter().GetResult();
        }finally{SynchronizationContext.SetSynchronizationContext(previous);}
    }

    static void NativeChecks(TrinityClient client,string? output,bool media,bool ai){
        var root=Directory.CreateTempSubdirectory("Trinity-studio-v2.0.0-");
        var library=new MediaLibrary(root.FullName,Path.Combine(root.FullName,"notes.json"));
        Directory.CreateDirectory(Path.GetDirectoryName(library.OutputFolder)!);
        var w=new MainWindow(client,true,library);
        void CheckRunning()
        {
            Check(w.BusyScreen.Visibility==Visibility.Visible && w.WelcomePanel.Visibility==Visibility.Collapsed &&
                w.NextDraft.Visibility==Visibility.Visible && w.ActionText.Text=="Cancel render",
                "native work replaces the welcome panel and identifies the editable next draft");
        }
        void CheckRestored()
        {
            Check(w.BusyScreen.Visibility==Visibility.Collapsed && w.WelcomePanel.Visibility==Visibility.Visible &&
                w.NextDraft.Visibility==Visibility.Collapsed && w.Renderer.IsEnabled && w.Generate.IsEnabled &&
                w.ActionText.Text!="Cancel render","native render controls restored. "+w.Status.Text);
        }
        var model=new InstalledModel("Stable Diffusion 1.5","test.safetensors","",1,true,"","");
        var modes=w.Modes.Children.OfType<Button>().ToList();
        w.NativeHealth(true,true,null);
        Check(!w.Generate.IsEnabled && w.Start.Visibility==Visibility.Collapsed,"no Java auto-start");
        w.NativeHealth(true,true,model);
        Check(w.Renderer.SelectedIndex==3 && w.Generate.IsEnabled,"native default and no service");
        Draw(w,1360,860,"native",output);
        Click(w.RainButton);
        Check(w.Rain.Paused && !w.Rain.Running && w.MotionText.Text=="Resume rain","pause blue rain");
        Click(w.RainButton);
        Check(!w.Rain.Paused && !w.Rain.Running && w.MotionText.Text=="Pause rain","hidden windows stay idle");
        var settings=Path.Combine(root.FullName,"settings");
        Check(!MotionPreference.IsPaused(settings) && MotionPreference.Save(true,settings) &&
            MotionPreference.IsPaused(settings) && MotionPreference.Save(false,settings) &&
            !MotionPreference.IsPaused(settings),"local rain preference round trip");
        File.Delete(Path.Combine(settings,"code-rain.txt"));
        Directory.Delete(settings);
        w.Prompt.Text="A lighthouse at night, sea spray, a starry sky, intricate print";
        w.Batch.SelectedIndex=1;
        w.Seed.Text="2147483647";
        try{w.NativeRequest();throw new Exception("Accepted seed overflow");}catch(TrinityException){}
        w.Seed.Text="240"; w.Steps.Text="10";w.Pixels.SelectedIndex=1;
        Check(w.NativeRequest() is {Seed:240,Steps:10,Width:512,Height:320},"image plan");
        w.Renderer.SelectedIndex=1;
        Check(w.Steps.Text=="20" && w.Seed.Text=="240", "new renderer has safe settings and keeps the seed");
        w.Steps.Text="24"; w.Cfg.Text="6.2";
        w.Renderer.SelectedIndex=3;
        Check(w.Steps.Text=="10" && w.Cfg.Text=="7" && w.Pixels.SelectedIndex==1,"restore native tuning");
        w.Renderer.SelectedIndex=1;
        Check(w.Steps.Text=="24" && w.Cfg.Text=="6.2","restore alternate tuning");
        w.Renderer.SelectedIndex=3;
        if(ai){
            w.NativeHealth(true,true,new NativeRender().Selected());
            Check(w.Generate.IsEnabled,"installed model");
            Pump(async () =>
            {
                string original=w.Prompt.Text;
                var pending=w.RunNative();
                CheckRunning();
                string plan=w.RunningPlan.Text;
                Check(plan.Contains("512 × 320") && plan.Contains("10 steps") && w.RenderCount.Text=="Image 1 of 2",
                    "the live image plan shows the submitted size, steps and batch count");
                Check(w.Prompt.IsEnabled && !w.Renderer.IsEnabled, "draft stays editable without changing the active route");
                Check(w.Batch.IsEnabled && w.Steps.IsEnabled && w.Seed.IsEnabled,"next image settings stay editable");
                w.Prompt.Text="The next picture";
                w.Batch.SelectedIndex=0;
                w.Steps.Text="23";
                w.Seed.Text="808";
                Check(w.RunningPlan.Text==plan && w.RenderCount.Text=="Image 1 of 2",
                    "typing the next draft cannot change the submitted render plan");
                Draw(w,1366,728,"working",output);
                await pending;
                CheckRestored();
                Check(w.Prompt.Text=="The next picture" && w.Caption.Text==original, "result matches submitted snapshot while edits survive");
                Check(w.Batch.SelectedIndex==0 && w.Steps.Text=="23" && w.Seed.Text=="808",
                    "next image settings survive completion of both submitted images");
                w.Prompt.Text=original;
                w.Batch.SelectedIndex=1;
                w.Steps.Text="10";
                w.Seed.Text="240";
            });
            Check(w.Save.IsEnabled && w.History.Items.Count==3 && w.Output.Source!=null &&
                w.Summary.Text.Contains("241") && Directory.GetFiles(library.OutputFolder,"*.png").Length==2,
                "two real images with incremented seed. "+w.Status.Text);
            Draw(w,1440,930,"batch",output);
            Draw(w,895,580,"batch",output);
            Check(w.Thumbnails.Children.Count==2 && w.Strip.Visibility==Visibility.Visible,"batch thumbnails");
            Click(w.StripToggle);
            Check(w.Strip.Visibility==Visibility.Collapsed && w.StripToggle.Visibility==Visibility.Visible,"preview toggle");
            Click(w.StripToggle);
            var draftSource=w.Output.Source;
            Click(w.Refine);
            Check(w.NativeRequest().Mode=="image-to-image" && w.NativeRequest().Source!=null,
                "reuse output from native studio");
            w.Steps.Text="10";w.Strength.Value=47;
            Pump(w.RunNative);
            CheckRestored();
            Check(w.CompareBar.Visibility==Visibility.Visible && w.History.Items.Count==4,"real comparison. "+w.Status.Text);
            w.Comparison.Value=40;
            Draw(w,1440,930,"ai-edit",output);
            Click(w.DraftButton);
            Check(w.History.SelectedIndex==0 && !w.Save.IsEnabled && w.Output.Source==draftSource &&
                draftSource!=null && w.Heading.Text=="Source image" && w.Commands.Visibility==Visibility.Collapsed,
                "return to draft shows the original input and clears result actions");
            Pump(async ()=>{
                w.History.SelectedIndex=1;
                using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(10));
                while(!w.Save.IsEnabled) await Task.Delay(10,timeout.Token);
            });
            foreach(var path in Directory.GetFiles(library.OutputFolder,"*.png"))
                File.SetLastWriteTimeUtc(path,DateTime.UtcNow.AddHours(-4));
            w.History.SelectedIndex=2;
            Check(!w.Save.IsEnabled && w.History.SelectedIndex==0 && w.Output.Source==draftSource &&
                w.Commands.Visibility==Visibility.Collapsed && w.Heading.Text=="Source image",
                "failed history selection cannot leave Save acting on another result");
        }
        Click(modes[2]);
        Check(!w.Save.IsEnabled && w.History.SelectedIndex==0 && w.Output.Source==null, "switch clears the old result and selection");
        w.NativeHealth(true,false,null);
        Check(w.Generate.IsEnabled && w.PromptBlock.Visibility==Visibility.Collapsed,"motion without a model");
        var file=Path.Combine(root.FullName,"scene.png");
        File.Copy(Path.GetFullPath(Path.Combine(AppContext.BaseDirectory,"fixtures/Trinity-PC-v1.0.0-preview.1-create.png")),file);
        Pump(()=>w.OpenSource(file,2));
        w.Treatment.SelectedIndex=3;
        w.Frames.Text="600"; w.Fps.Text="30";
        Check(w.NativeRequest() is {Frames:600,Fps:30,Treatment:"Pan right"} && w.Duration.Text.Contains("20 seconds"),"long clip timing");
        w.Frames.Text="36";w.Fps.Text="12";w.Fit.IsChecked=true;
        Draw(w,1360,860,"camera",output);
        Draw(w,895,580,"camera",output);
        CheckFrameTimes();
        if(media){
            Pump(w.CompareVideo);
            Check(w.Comparison.Value==50 && w.Original.Source!=null && !w.Save.IsEnabled,"camera preview. "+w.Status.Text);
            Draw(w,1360,860,"preview",output);
            Check(w.ShowAfter.Content.ToString()=="Show end" && w.ShowBefore.Content.ToString()=="Show start" &&
                w.Comparison.ToolTip.ToString()!.Contains("start"),"preview uses camera labels");
            Click(w.ShowAfter);
            Check(w.Comparison.Value==0 && w.ReferenceFrame.Visibility==Visibility.Collapsed,"camera end frame");
            ResetSplit(w.Comparison);
            w.Treatment.SelectedIndex=0;
            Check(w.CompareBar.Visibility==Visibility.Collapsed,"changed preview clears");
            w.Treatment.SelectedIndex=3;
            Pump(w.RunNative);
            CheckRestored();
            Check(w.Output.Source!=null && w.ViewMovie.IsEnabled && w.Summary.Text.Contains("3 s"),"rendered MP4. "+w.Status.Text);
            string renderedClip=Directory.GetFiles(library.OutputFolder,"*.mp4").Single();
            CheckMovieInfo(client,library,renderedClip,output);
            var capture=new FrameWindow(renderedClip,library);
            try{
                Pump(capture.LoadClip);
                Check(capture.Preview.Source!=null && capture.SaveButton.IsEnabled,"capture first frame. "+capture.Details.Text);
                Pump(()=>CheckFrameNavigation(capture,output));
                Pump(async ()=>{
                    capture.Timeline.Value=.35;
                    capture.Timeline.Value=1.24;
                    capture.Timeline.Value=capture.Timeline.Maximum;
                    await capture.LastSeek;
                });
                Check(capture.Preview.Opacity==1 && capture.EditButton.IsEnabled,"last seek wins. "+capture.Details.Text);
                Check(capture.StepBack.IsEnabled && !capture.StepNext.IsEnabled,"cannot step past the last frame");
                var content=(FrameworkElement)capture.Content;
                content.Measure(new Size(910,650));content.Arrange(new Rect(0,0,910,650));content.UpdateLayout();
                SaveScreen(content,910,650,"frame",output);
                Pump(()=>capture.Commit(true));
                Check(capture.Saved!=null && File.Exists(capture.Saved) && capture.Edit,"capture to library");
            }finally{capture.ReleaseFrame();}
            Pump(()=>CheckFrameLifetime(renderedClip,library,capture.Saved));
            Click(w.Restyle);
            Check(!w.Save.IsEnabled && w.ViewMovie.IsEnabled && w.ViewMovie.Content.ToString()=="Play source video",
                "retained video playback after reuse");
            w.Treatment.SelectedIndex=2; w.OriginalSound.IsChecked=false;
            Check(w.NativeRequest() is {Mode:"video-to-video",Treatment:"Monochrome",KeepAudio:false},"grade plan");
            Pump(w.CompareVideo);
            Check(w.CompareBar.Visibility==Visibility.Visible && w.AfterLabel.Text=="Grade","grade preview. "+w.Status.Text);
            Check(w.Movie.Visibility==Visibility.Collapsed, "a still proof has no misleading play action");
            Draw(w,1360,860,"grade-proof",output);
            Check(w.ShowAfter.Content.ToString()=="Show grade" && w.ShowBefore.Content.ToString()=="Show original",
                "grade comparison labels");
            Click(w.ShowBefore);
            Check(w.Comparison.Value==100,"compare the full original frame");
            ResetSplit(w.Comparison);
            Pump(w.RunNative);
            CheckRestored();
            Check(Directory.GetFiles(library.OutputFolder,"*.mp4").Length==2 && w.Summary.Text.Contains("Monochrome"),"grade. "+w.Status.Text);
            Draw(w,1360,860,"native-grade",output);
            Click(modes[2]);
            w.Frames.Text="600";
            w.Pixels.SelectedIndex=6;
            Pump(async ()=>{
                var run=w.RunNative();
                CheckRunning();
                await Task.Delay(350);
                w.AskToClose();
                Check(w.ClosePrompt.Visibility==Visibility.Visible && !w.StudioRoot.IsEnabled &&
                    w.ContinueWork.Content.ToString()=="Keep working","offer to stop without closing immediately");
                Draw(w,1366,730,"close-render",output);
                Draw(w,895,580,"close-render",output);
                Click(w.ContinueWork);
                Check(w.StudioRoot.IsEnabled && w.ClosePrompt.Visibility==Visibility.Collapsed &&
                    w.ActionText.Text=="Cancel render","declining close leaves work running");
                CheckRunning();
                Click(w.Generate);
                await run;
                CheckRestored();
            });
            Check(w.Status.Text.StartsWith("Cancelled") && !Directory.GetDirectories(library.OutputFolder).Any() &&
                Directory.GetFiles(library.OutputFolder,"*.mp4").Length==2,"cancel actual render. "+w.Status.Text);
            Pump(async ()=>{
                var run=w.RunNative();
                CheckRunning();
                await Task.Delay(350);
                w.AskToClose();
                Click(w.CancelAndClose);
                Check(w.CancelAndClose.Visibility==Visibility.Collapsed && w.ContinueWork.Content.ToString()=="Stay open",
                    "confirming close requests one cancellation");
                await run;
                CheckRestored();
            });
            Check(w.Status.Text.StartsWith("Cancelled") && w.ClosePrompt.Visibility==Visibility.Collapsed &&
                w.StudioRoot.IsEnabled && !Directory.GetDirectories(library.OutputFolder).Any() &&
                Directory.GetFiles(library.OutputFolder,"*.mp4").Length==2,"cancel on close preserves completed work");
        }
        File.SetLastWriteTimeUtc(file,DateTime.UtcNow.AddHours(-3));
        try{w.NativeRequest();throw new Exception("Changed source accepted.");}catch(TrinityException){}
        Check(w.Treatment.SelectedIndex==3 && w.Fit.IsChecked==true,"independent drafts");
        Click(modes[0]);
        Check(w.Batch.SelectedIndex==1 && w.Seed.Text=="240","batch restored");
        w.ApplyRecipe(Recipe.From(new NativePlan("text-to-image","In the blue",Negative:"rain",Width:960,Height:640,
            Seed:0,Model:model.FileName,Guidance:6.5,Steps:28)));
        w.NativeHealth(true,true,model);
        Check(w.NativeRequest() is {Width:960,Height:640,Seed:0,Steps:28,Guidance:6.5,Negative:"rain",Prompt:"In the blue",Source:null} &&
            w.Batch.SelectedIndex==0 && w.Commands.Visibility==Visibility.Collapsed,"reopen portable recipe");
        Console.WriteLine($"Passed native studio, drafts, changed-file protection. Media {media}, AI {ai}.");
        if(!media && !ai){File.Delete(file);Directory.Delete(Path.GetDirectoryName(library.OutputFolder)!);root.Delete();}
    }
}
