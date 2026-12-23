using System.IO;
using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Threading;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void Check(bool ok,string what){
        if(!ok)throw new Exception("Expected "+what);
    }
    static void Draw(MainWindow w,int width,int height,string name,string? path){
        var root=(FrameworkElement)w.Content;
        root.Measure(new Size(width,height));root.Arrange(new Rect(0,0,width,height));root.UpdateLayout();
        Check(!w.IsLoaded && !w.IsVisible,"no window");
        foreach(var elem in new FrameworkElement[]{w.History,w.Generate,w.Modes,w.Prompt,w.Start,w.Refresh,w.Capture,w.Save,w.FilesButton,w.CompareBar}){
            if(elem.Visibility==Visibility.Collapsed || elem.Parent is FrameworkElement {Visibility:Visibility.Collapsed} || elem.Name=="Prompt" && elem.Parent is FrameworkElement panel && panel.Parent is FrameworkElement {Visibility:Visibility.Collapsed})continue;
            var p=elem.TranslatePoint(new Point(0,0),root);
            Check(elem.ActualWidth>=(elem==w.Capture?35:42) && elem.ActualHeight>=12 && p.X>=0 && p.Y>=0 &&
                p.X+elem.ActualWidth<=width && p.Y+elem.ActualHeight<=height,elem.Name+" bounds at "+width+" "+p+" "+elem.RenderSize);
        }
        SaveScreen(root,width,height,name,path);
    }
    static void SaveScreen(FrameworkElement root,int width,int height,string name,string? path){
        if(path!=null){
            var bitmap=new RenderTargetBitmap(width,height,96,96,PixelFormats.Pbgra32);
            bitmap.Render(root);
            var encoder=new PngBitmapEncoder();encoder.Frames.Add(BitmapFrame.Create(bitmap));
            using var file=File.Create(Path.Combine(path,name+"-"+width+".png"));
            encoder.Save(file);
        }
    }
    static BitmapSource Fixture(bool alternative=false){
        const int w=912,h=576;
        byte[] pixels=new byte[w*h*4];
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double k=0.5+0.5*Math.Sin((x*.011+Math.Sin(y*.016))*2);
            int i=4*(y*w+x);
            pixels[i]=(byte)(125+103*(alternative?1-k:k));
            pixels[i+1]=(byte)(54+139d*x/w);
            pixels[i+2]=(byte)(210d*y/h);pixels[i+3]=255;
        }
        var encoder=new PngBitmapEncoder();encoder.Frames.Add(BitmapFrame.Create(BitmapSource.Create(w,h,96,96,PixelFormats.Bgra32,null,pixels,w*4)));
        using var stream=new MemoryStream();encoder.Save(stream);
        return MainWindow.Decode(stream.ToArray());
    }
    static void Click(Button btn)=>btn.RaiseEvent(new RoutedEventArgs(Button.ClickEvent));
    static void DrawUpscale(UpscaleWindow w,string state,string? output){
        var root=(FrameworkElement)w.Content;
        foreach(var (width,height) in new[]{(659,468),(1030,680),(1600,970)}){
            root.Measure(new Size(width,height));root.Arrange(new Rect(0,0,width,height));root.UpdateLayout();
            Check(!w.IsLoaded && !w.IsVisible,"upscale tests remain offscreen");
            foreach(var elem in new FrameworkElement[]{w.Choose,w.View,w.ProcessButton,w.Dismiss,w.SaveCopy,w.SaveFiles,
                w.SettingsScroller,w.DoubleSize,w.FourSize,w.Classic,w.Neural,w.Notice,w.Compare,w.ZoomPanel}){
                if(elem.Visibility==Visibility.Collapsed || elem.Parent is FrameworkElement {Visibility:Visibility.Collapsed} || elem.Name=="Prompt" && elem.Parent is FrameworkElement panel && panel.Parent is FrameworkElement {Visibility:Visibility.Collapsed})continue;
                var p=elem.TranslatePoint(new Point(),root);
                Check(elem.ActualWidth>=35 && elem.ActualHeight>=10 && p.X>=0 && p.Y>=0 &&
                    p.X+elem.ActualWidth<=width && p.Y+elem.ActualHeight<=height,
                    "upscale "+state+" "+elem.Name+" at "+width+", "+p+" "+elem.RenderSize);
            }
            Check(w.View.ActualHeight>160 && w.SettingsScroller.ScrollableWidth==0,"upscale settings remain usable");
            var method=w.Neural.TranslatePoint(new Point(),w.SettingsScroller);
            Check(method.Y>=0 && method.Y+w.Neural.ActualHeight<=w.SettingsScroller.ViewportHeight+1,
                $"whole AI choice visible in {state} at {width}: bottom {method.Y+w.Neural.ActualHeight}, viewport {w.SettingsScroller.ViewportHeight}");
            if(width<1500)SaveScreen(root,width,height,"upscale-"+state,output);
        }
    }
    static void TestUpscale(TrinityClient client,string? output){
        // No media tools, models, renderer, network or live installation are used here.
        var window=new UpscaleWindow(client);
        void Choices(int scale,bool neural){
            foreach(var (button,chosen) in new[]{(window.DoubleSize,scale==2),(window.FourSize,scale==4),
                (window.Classic,!neural),(window.Neural,neural)})
                Check(AutomationProperties.GetItemStatus(button)==(chosen?"Selected":""),
                    $"accessible choice for {button.Name} at {scale}x with AI {neural}");
        }
        window.AvailabilityChanged(false,"The AI model is missing. Lanczos is available.");
        Choices(2,false);
        Check(window.Choose.IsEnabled && !window.SaveCopy.IsEnabled && !window.SaveFiles.IsEnabled && !window.ProcessButton.IsEnabled &&
              !window.Neural.IsEnabled,"available offline without a model");
        DrawUpscale(window,"empty",output);
        var before=Fixture();
        var after=Fixture(true);
        window.SetInput(new MediaInfo(912,576,false,false),before,"Original.png");
        Check(window.ProcessButton.IsEnabled && window.OutputSize.Text=="1824 × 1152","2x exact image dimensions");
        window.AvailabilityChanged(true,"Ready");
        Click(window.FourSize);
        Choices(4,false);
        Check(window.OutputSize.Text=="3648 × 2304","4x exact image dimensions");
        Click(window.Neural);
        Choices(4,true);
        Check(window.Neural.IsEnabled && window.ProcessButton.IsEnabled,"eligible AI choice");
        window.SetResult("preview.png",after);
        Check(window.SaveCopy.IsEnabled && window.SaveFiles.IsEnabled && window.Compare.Visibility==Visibility.Visible &&
              window.AfterLabel.Text.Contains("Real-ESRGAN"),"enable comparison and export after processing");
        DrawUpscale(window,"compare",output);
        Click(window.ShowBefore);
        Check(window.Split.Value==100 && window.Handle.Visibility==Visibility.Collapsed &&
            window.Divider.Visibility==Visibility.Collapsed,"full original without a divider");
        Click(window.ShowAfter);
        Check(window.Split.Value==0 && window.Before.Clip.Bounds.Width==0 &&
            window.BeforeBadge.Visibility==Visibility.Collapsed,"full enlargement with one click");
        ResetSplit(window.Split);
        Check(window.Handle.Visibility==Visibility.Visible,"reveal divider again");
        window.Split.Value=25;
        var left=((RectangleGeometry)window.Before.Clip).Rect;
        var right=((RectangleGeometry)window.After.Clip).Rect;
        Check(Math.Abs(left.Width/window.Before.Width-.25)<.001 && left.Right==right.Left,"matching comparison clips");
        Click(window.More);
        Check(window.Fit.IsEnabled && window.Before.Width==window.After.Width,"synchronized zoom");
        Click(window.Fit);
        Click(window.DoubleSize);
        Choices(2,true);
        Check(window.AfterLabel.Text.Contains("4×") && window.SaveCopy.IsEnabled &&
            window.Notice.Text.Contains("4×"),"changing choices keeps the processed result identified");
        window.SetInput(new MediaInfo(3840,2160,true,false),before,"Movie.mp4");
        Choices(2,false);
        Check(!window.Neural.IsEnabled && window.DoubleSize.IsEnabled && !window.FourSize.IsEnabled &&
            !window.SaveCopy.IsEnabled && !window.SaveFiles.IsEnabled && window.OutputSize.Text=="7680 × 4320","8K output limit, no stale result");
        window.SetResult("movie.mp4",after);
        Check(window.ZoomHint.Text.Contains("First frame"),"video preview describes first frame");
        DrawUpscale(window,"video",output);
        window.SetInput(new MediaInfo(512,320,false,true),before,"Transparent.png");
        Check(!window.Neural.IsEnabled && window.FourSize.IsEnabled,"transparent images stay on Lanczos");
        window.SetInput(new MediaInfo(8000,8000,false,false),null,"Large.png");
        Choices(0,false);
        Check(!window.ProcessButton.IsEnabled && window.LimitHint.Visibility==Visibility.Visible,"impossible output disabled");
        var root=Directory.CreateTempSubdirectory("trinity-upscale-check-");
        try{
            string src=Path.Combine(root.FullName,"original.png"),dst=Path.Combine(root.FullName,"copy.png");
            File.WriteAllBytes(src,[4,3,2,1]);
            UpscaleWindow.SaveNew(src,dst,CancellationToken.None).GetAwaiter().GetResult();
            File.WriteAllBytes(src,[1,2,3,4]);
            foreach(var target in new[]{src,dst}){
                try{UpscaleWindow.SaveNew(src,target,CancellationToken.None).GetAwaiter().GetResult();throw new Exception("Allowed overwrite");}
                catch(TrinityException){}
            }
            Check(File.ReadAllBytes(src)[0]==1 && File.ReadAllBytes(dst)[0]==4,"never overwrite existing copies or original");
            try{UpscaleWindow.SaveNew(src,dst+".png",new CancellationToken(true)).GetAwaiter().GetResult();throw new Exception("Ignored cancellation");}
            catch(OperationCanceledException){}
            Check(root.GetFiles().Length==2,"cancelled copy leaves no partial file");
        } finally{
            foreach(var part in root.GetFiles())part.Delete();
            root.Delete();
        }
        Console.WriteLine("Passed offscreen upscaling, comparison, privacy, exact dimensions, limits and safe export tests.");
    }
    static IEnumerable<Button> Buttons(DependencyObject parent){
        for(int i=0;i<VisualTreeHelper.GetChildrenCount(parent);i++){
            var node=VisualTreeHelper.GetChild(parent,i);
            if(node is Button button){yield return button;continue;}
            foreach(var nested in Buttons(node))yield return nested;
        }
    }
    static void DrawModels(ModelsWindow w,string view,string? output){
        var root=(FrameworkElement)w.Content;
        foreach(var (width,height) in new[]{(662,455),(935,700),(1460,970)}){
            root.Measure(new Size(width,height));root.Arrange(new Rect(0,0,width,height));root.UpdateLayout();
            Check(!w.IsLoaded && !w.IsVisible,"model manager remains offscreen");
            foreach(var elem in new FrameworkElement[]{w.FolderButton,w.ImportButton,w.LibraryTab,w.CatalogTab,
                    w.HubTab,w.RefreshButton,w.DoneButton,w.Scroll,w.Query,w.FindButton}){
                if(w.Lookup.Visibility!=Visibility.Visible && (elem==w.Query || elem==w.FindButton))continue;
                var p=elem.TranslatePoint(new Point(0,0),root);
                Check(elem.ActualWidth>=42 && elem.ActualHeight>=12 && p.X>=0 && p.Y>=0 &&
                    p.X+elem.ActualWidth<=width && p.Y+elem.ActualHeight<=height,
                    view+" "+elem.Name+" bounds at "+width+" "+p+" "+elem.RenderSize);
            }
            Check(w.Scroll.ViewportHeight>75 && w.Scroll.ScrollableWidth==0,"usable model list for "+view);
            if(w.Empty.Visibility==Visibility.Visible && w.ResumeSection.Visibility!=Visibility.Visible &&
                w.EmptyButton.Visibility==Visibility.Visible){
                var end=w.EmptyButton.TranslatePoint(new Point(0,w.EmptyButton.ActualHeight),w.Scroll);
                Check(end.Y<=w.Scroll.ActualHeight+1,"catalog shortcut visible at "+width+": "+end.Y+" / "+w.Scroll.ActualHeight);
            }
            foreach(var btn in Buttons(w.ModelList).Where(b=>b.Visibility==Visibility.Visible)){
                var p=btn.TranslatePoint(new Point(0,0),root);
                Check(btn.ActualWidth>=40 && p.X>=0 && p.X+btn.ActualWidth<=width,
                    view+" "+btn.Content+" horizontal bounds at "+width);
            }
            SaveScreen(root,width,height,"models-"+view,output);
        }
    }
    static void TestModels(TrinityClient client,string? output){
        // No requests, windows, model downloads or edits to the actual library.
        var scratch=Path.Combine(Path.GetTempPath(),"trinity-layout-"+Guid.NewGuid().ToString("N"));
        var library=new ModelLibrary(scratch);
        var manager=new ModelsWindow(client,library);
        var catalog=ModelDownloads.Catalog;
        CheckModelReview(client,output);
        var installed=catalog.Take(3).Select((m,i)=>new InstalledModel(
            m.Name,m.FileName,m.Hash,m.Size,i==0,m.Source,m.Terms)).ToList();
        manager.DisplayInventory(installed,[],22_000_000_000);
        DrawModels(manager,"library",output);
        Check(manager.ModelList.Items.Count==3 && manager.Empty.Visibility==Visibility.Collapsed,"installed models");
        var actions=Buttons(manager.ModelList).Where(b=>b.Visibility==Visibility.Visible).ToList();
        Check(actions.Count(b=>Equals(b.Content,"Verify"))==3 && actions.Count(b=>Equals(b.Content,"Use"))==2 &&
            actions.Count(b=>Equals(b.Content,"Remove") && b.IsEnabled)==2 &&
            actions.Count(b=>Equals(b.Content,"Remove") && !b.IsEnabled)==1,"protect the selected model");
        Click(manager.CatalogTab);
        DrawModels(manager,"catalog",output);
        Check(manager.ModelList.Items.Count==catalog.Count && catalog.Count>3 &&
            Buttons(manager.ModelList).Any(b=>Equals(b.Content,"Download") && b.Visibility==Visibility.Visible),
            "available new downloads");
        Click(manager.HubTab);
        DrawModels(manager,"search",output);
        Check(manager.Lookup.Visibility==Visibility.Visible && !manager.FindButton.IsEnabled,"search starts empty");
        manager.Query.Text="Lykon/DreamShaper";
        Check(manager.FindButton.IsEnabled && manager.Placeholder.Visibility==Visibility.Collapsed,"repository entry");
        manager.DisplayMatches(catalog.Where(o=>o.Name.Contains("DreamShaper")).ToList());
        DrawModels(manager,"results",output);
        Check(manager.ModelList.Items.Count>=2,"multiple file choices");
        manager.Query.Clear();
        Check(!manager.FindButton.IsEnabled && manager.ModelList.Items.Count==0,"changing search clears previous matches");
        Click(manager.LibraryTab);
        manager.DisplayInventory([],[],22_000_000_000);
        DrawModels(manager,"empty",output);
        Check(manager.Empty.Visibility==Visibility.Visible && manager.EmptyButton.Visibility==Visibility.Visible,"empty library");
        Click(manager.EmptyButton);
        Check(manager.ModelList.Items.Count==catalog.Count,"catalog shortcut");
        var offered=catalog.Last();
        var part=Path.Combine(scratch,".trinity-"+offered.Hash+".part");
        Directory.CreateDirectory(scratch);
        try{
            File.WriteAllBytes(part,new byte[1024]);
            File.WriteAllText(part+".json",System.Text.Json.JsonSerializer.Serialize(offered));
            Click(manager.LibraryTab);
            manager.DisplayInventory(installed,new ModelDownloads(library).Paused(),22_000_000_000);
            DrawModels(manager,"paused",output);
            Check(manager.ResumeSection.Visibility==Visibility.Visible && manager.PausedList.Items.Count==1 &&
                Buttons(manager.PausedList).Any(b=>Equals(b.Content,"Resume") && b.Visibility==Visibility.Visible) &&
                Buttons(manager.PausedList).Any(b=>Equals(b.Content,"Discard") && b.Visibility==Visibility.Visible),
                "saved partial offers resume and discard");
        }finally{
            File.Delete(part);
            File.Delete(part+".json");
            Directory.Delete(scratch);
        }
        Console.WriteLine("Passed offscreen library, catalog, search, file results, selection protection and empty state checks.");
    }
    // Produce the executable icon from the same vector artwork as the window chrome.
    static void Icon(App host,string path){
        var image=(DrawingImage)host.FindResource("Brand");
        var frames=new List<byte[]>();
        int[] sizes=[16,24,32,48,64,128,256];
        foreach(int side in sizes){
            var visual=new DrawingVisual();
            using(var g=visual.RenderOpen())g.DrawImage(image,new Rect(0,side*.09,side,side*.82));
            var frame=new RenderTargetBitmap(side,side,96,96,PixelFormats.Pbgra32);frame.Render(visual);
            var png=new PngBitmapEncoder();png.Frames.Add(BitmapFrame.Create(frame));
            using var buffer=new MemoryStream();png.Save(buffer);frames.Add(buffer.ToArray());
        }
        using var file=new BinaryWriter(File.Create(Path.Combine(path,"Trinity.ico")));
        file.Write((ushort)0);file.Write((ushort)1);file.Write((ushort)sizes.Length);
        int offset=6+16*sizes.Length;
        for(int i=0;i<sizes.Length;i++){
            file.Write((byte)(sizes[i]%256));file.Write((byte)(sizes[i]%256));file.Write((ushort)0);
            file.Write((ushort)1);file.Write((ushort)32);file.Write(frames[i].Length);file.Write(offset);
            offset+=frames[i].Length;
        }
        foreach(var bytes in frames)file.Write(bytes);
    }
    static void TestStudioSource(TrinityClient client,EngineInfo info,string? output){
        string examples=Path.GetFullPath(Path.Combine(AppContext.BaseDirectory,"fixtures"));
        string Source(string kind)=>Path.Combine(examples,"Trinity-PC-v1.0.0-preview.1-"+kind+".png");
        var w=new MainWindow(client,true);
        var previous=SynchronizationContext.Current;
        try{
            SynchronizationContext.SetSynchronizationContext(new DispatcherSynchronizationContext());
            var open=w.OpenSource(Source("create"),1);
            if(!open.IsCompleted){
                var frame=new DispatcherFrame();
                open.GetAwaiter().OnCompleted(()=>frame.Continue=false);
                Dispatcher.PushFrame(frame);
            }
            open.GetAwaiter().GetResult();
        }finally{SynchronizationContext.SetSynchronizationContext(previous);}
        var original=w.Output.Source as BitmapSource;
        Check(original is {PixelWidth:512,PixelHeight:512} && w.LocalOnly.IsChecked==true &&
            w.Commands.Visibility==Visibility.Collapsed,"picked image gets a local preview with private defaults");
        w.Prompt.Text="A small blue glass teapot on a pale wooden table, studio still life, soft side lighting";
        w.Seed.Text="3518";
        w.Renderer.SelectedIndex=0;w.ShowHealth(info);
        Check(w.Request().Mode=="image-to-image" && w.Request().Strength==.25,"local draft prepared without submission");
        var result=new Job(new string('c',32),"image-to-image","local","completed","Done",w.Prompt.Text,
            512,512,3518,true){Model="SD 1.5",Route="local"};
        w.SetJobs([result],result.Id);
        w.Present(result,MainWindow.Decode(File.ReadAllBytes(Source("refine"))),original);
        w.Comparison.Value=50;
        w.Status.Text="Saved to Trinity’s output folder. Save as makes an additional copy.";
        Draw(w,1460,970,"refinement",output);
        Console.WriteLine("Passed native file preview, private defaults and image comparison.");
    }
    [STAThread]
    static void Main(string[] args){
        var app=new App{LayoutOnly=true};app.InitializeComponent();
        using var client=new TrinityClient();
        string? output=args.Length>0?args[0]:null;
        if(output!=null)Icon(app,output);
        if(args.Contains("--files")){TestFiles(client,output);return;}
        if(args.Contains("--ideas")){TestNavigation(client,output);return;}
        TestComposition(client,output);
        TestDetailView(client,output);
        TestNavigation(client,output);
        TestFinder(client,output);
        TestSetup(client,output);
        InspectProgress(client,output);
        CheckResultBar(client,output);
        TestFraming(client,output,args.Contains("--media"));
        CycleDrafts(client);
        TestReplacement(client,output);
        CheckSound(client,output);
        CheckSourceChoice(client,output,args.Contains("--media"));
        NativeChecks(client,output,args.Contains("--media"),args.Contains("--ai"));
        var w=new MainWindow(client,true);
        Draw(w,895,580,"empty",output);Draw(w,1360,860,"empty",output);Draw(w,3440,1370,"wide",output);
        Check(w.Models.IsEnabled && w.Models.ActualWidth>50,"offline model manager entry");
        TestModels(client,output);
        ModelIntegrity(client,output,args.Contains("--large"));
        Check(w.UpscaleFile.IsEnabled,"offline upscale entry");
        TestUpscale(client,output);
        if(args.Contains("--media"))CheckUpscaleActivity(client,output);
        TestFiles(client,output);
        Check(MainWindow.SourceWorkflow("still.JPG",0)==1 && MainWindow.SourceWorkflow("still.png",2)==2 &&
            MainWindow.SourceWorkflow("clip.mp4",0)==3 && MainWindow.SourceWorkflow("notes.pdf",0)==-1,"file drop routing");
        var startup=new EngineInfo(true,"On demand · SD 1.5","local","SD 1.5",[],
            new[]{"text-to-image","image-to-image","image-to-video","video-to-video"}
                .Select(id=>new Workflow(id,true,"Available",false,false)).ToArray());
        TestStudioSource(client,startup,output);
        Check(app.Windows.OfType<Window>().All(window=>!window.IsVisible && !window.IsLoaded),"offscreen dispatcher never opens a window");
        w.Renderer.SelectedIndex=0;
        w.ShowHealth(startup);
        Check(w.Generate.IsEnabled && w.Connection.Text.Contains("Connected"),"local render ready");
        Draw(w,1360,860,"studio",output);
        w.Renderer.SelectedIndex=2;
        var choices=startup with{Checkpoints=["first.safetensors","second.safetensors"],
            Workflows=[new("text-to-image",false,"Select a checkpoint",false,false)]};
        w.ShowHealth(choices);
        Check(w.Checkpoint.SelectedIndex==-1 && !w.Generate.IsEnabled,"multiple models require a choice");
        w.Checkpoint.SelectedIndex=1;
        Check(w.Generate.IsEnabled,"chosen ComfyUI checkpoint can render");
        w.ShowHealth(choices with{Checkpoints=["first.safetensors"]});
        Check(!w.Generate.IsEnabled && w.Checkpoint.SelectedIndex==-1,"missing selection never silently replaced");
        w.Renderer.SelectedIndex=0;
        w.ShowHealth(startup);
        var buttons=w.Modes.Children.OfType<Button>().ToList();
        w.Prompt.Text="A blue whale in space";w.Seed.Text="0";
        Check(w.Request().Mode=="text-to-image" && w.Request().Seed==0,"valid zero seed");
        Click(buttons[1]);
        Check(w.Prompt.Text=="" && w.LocalOnly.IsChecked==true && w.Amount.Visibility==Visibility.Visible,"private edit draft");
        try{w.Request();throw new Exception("Missing source accepted");}catch(TrinityException){}
        Click(buttons[0]);
        Check(w.Prompt.Text=="A blue whale in space" && w.Seed.Text=="0","prompt recovery");
        w.Steps.Text="900";
        try{w.Request();throw new Exception("Invalid steps accepted");}catch(TrinityException){}
        w.Steps.Text="20";
        var picture=Fixture();
        var still=new Job(new string('a',32),"text-to-image","local","completed","Done","Abstract light in blue and violet",912,576,42,true);
        var clip=new Job(new string('b',32),"image-to-video","java","completed","Done","Slow zoom in",512,320,18,false);
        w.SetJobs([still],still.Id);
        w.Present(still,picture);
        Pump(()=>w.OpenSubmittedJob(clip,new CancellationToken(true)));
        Check(!w.Save.IsEnabled && w.History.SelectedIndex==0 && w.History.Items.Count==3 &&
            w.Commands.Visibility==Visibility.Collapsed && w.Status.Text.Contains("saved"),
            "stopping a published preview clears the previous Save target and keeps history");
        Pump(()=>w.OpenSubmittedJob(clip with{Status="cancelled"},CancellationToken.None));
        Check(!w.Save.IsEnabled && w.History.SelectedIndex==0 && w.Status.Text.Contains("cancelled") &&
            w.History.Items.Count==3,"cancelled service jobs keep the draft without duplicating history");
        Pump(()=>w.OpenSubmittedJob(clip,CancellationToken.None));
        Check(w.Save.IsEnabled && w.History.SelectedIndex==1 && w.ViewMovie.IsEnabled,
            "completed service video opens with the matching Save target");
        w.SetJobs([clip,still],still.Id);
        w.Present(still,picture);
        Check(w.UpscaleResult.IsEnabled && w.Commands.Visibility==Visibility.Visible,"upscale a picture directly");
        Pump(()=>w.PrepareResult(still,1));
        Check(w.Request().Strength==.25 && !w.LocalOnly.IsEnabled && w.LocalOnly.IsChecked==true && w.Request().Mode=="image-to-image","edit from private result");
        Draw(w,1360,860,"edit",output);Draw(w,895,580,"edit",output);
        w.Present(still with {Mode="image-to-image",Model="SD 1.5"},Fixture(true),picture);
        Check(w.CompareBar.Visibility==Visibility.Visible && w.Comparison.Value==0,"new edit shown in full");
        w.Comparison.Value=40;
        Draw(w,1360,860,"compare",output);Draw(w,895,580,"compare",output);
        Check(w.ReferenceFrame.Clip.Bounds.Width>100 &&
            Math.Abs(w.ReferenceFrame.Clip.Bounds.Width-w.ReferenceFrame.ActualWidth*.4)<1 &&
            w.SplitLine.Visibility==Visibility.Visible,"source clip follows the slider and window");
        w.Comparison.Value=100;
        Check(w.SplitLine.Visibility==Visibility.Collapsed && w.Original.Source==picture,"show entire original");
        w.Present(still,picture);
        Check(w.CompareBar.Visibility==Visibility.Collapsed && w.Original.Source==null,"clear comparison for unrelated results");
        w.Strength.Value=65;
        Check(w.Request().Strength==.65 && w.Percent.Text=="65%","strength slider");
        Pump(()=>w.PrepareResult(still,2));
        Check(w.Request().Frames==33 && w.Request().Mode=="image-to-video","animate");
        w.Segments.Text="3";
        Check(w.Duration.Text.StartsWith("97 frames",StringComparison.Ordinal),"shared transition calculation");
        w.Renderer.SelectedIndex=2;w.Frames.Text="22";
        try{w.Request();throw new Exception("Bad Wan frame count accepted");}catch(TrinityException){}
        w.Present(clip,null);
        Check(w.UpscaleResult.IsEnabled && w.Commands.Visibility==Visibility.Visible,"upscale a video directly");
        w.SetJobs([clip,still],clip.Id);
        Pump(()=>w.PrepareResult(clip,3));
        Check(w.Request().Mode=="video-to-video" && w.Request().AiRestyle==false && w.ViewMovie.IsEnabled,"full grade");
        Check(w.Movie.Visibility==Visibility.Visible && w.ViewMovie.Content.ToString()=="Play source video" &&
            !w.Save.IsEnabled && w.Commands.Visibility==Visibility.Collapsed, "play source without old edit actions");
        Check(w.Welcome.Text=="Video selected" && w.CanvasAction.Content.ToString()=="Choose another video",
            "a selected video never asks for a missing source");
        Draw(w,1120,720,"grade",output);
        w.Renderer.SelectedIndex=0;
        Check(w.Request().AiRestyle==true,"AI treatment");
        w.ShowHealth(startup);
        Check(!w.Generate.IsEnabled,"grading availability cannot enable AI video restyle");
        Console.WriteLine("Passed WPF offscreen checks for four workflows, result reuse, drafts, private sources and resizing.");
    }
}
