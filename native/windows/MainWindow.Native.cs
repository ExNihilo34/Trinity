using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using System.Windows.Automation;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    readonly NativeRender localRenderer=new();
    InstalledModel? nativeModel;
    IReadOnlyList<HistoryEntry> session => drafts.Results;
    readonly Dictionary<string,BitmapSource> tiles=new();
    bool hidePreviews;
    void ToggleStrip(object? sender,RoutedEventArgs? e){
        if(!Direct || busy || session.Count<2)return;
        hidePreviews=!hidePreviews;
        ArrangeStrip();
    }
    void ArrangeStrip(string? current=null){
        bool available=Direct && jobs.Count>1 && jobs[0].Renderer=="native";
        double width=((FrameworkElement)Content).ActualWidth;
        int limit=width<1090?4:width<1390?6:8;
        Strip.Visibility=Visible(available && !hidePreviews);
        StripToggle.Visibility=Visible(available && hidePreviews);
        Thumbnails.Children.Clear();
        if(Strip.Visibility!=Visibility.Visible)return;
        current??=displayed?.Id;
        var recent=jobs.Take(limit).ToList();
        if(jobs.FirstOrDefault(j=>j.Id==current) is Job chosen && !recent.Contains(chosen))
            recent[^1]=chosen;
        foreach(var job in recent){
            bool active=job.Id==current;
            string label=JobTitle(job);
            var button=new Button{Padding=new Thickness(2),Margin=new Thickness(0,0,7,0),
                Width=width<1090?64:78,Height=49,ToolTip=label,
                BorderThickness=new Thickness(2),BorderBrush=ColorOf(active?"Ice":"Line"),
                Background=ColorOf("Surface"),HorizontalContentAlignment=HorizontalAlignment.Stretch,
                Content=tiles.TryGetValue(job.Id,out var tile)?new Image{Source=tile,Stretch=Stretch.UniformToFill,ClipToBounds=true}:
                    (job.Video?"MP4":"PNG")};
            AutomationProperties.SetName(button,label);
            AutomationProperties.SetItemStatus(button,active?"Selected":"");
            button.Click+=(_,_)=>{
                if(!busy)History.SelectedIndex=jobs.ToList().FindIndex(x=>x.Id==job.Id)+1;
            };
            Thumbnails.Children.Add(button);
        }
    }
    void Tile(string id,BitmapSource image){
        // Copy to a new, small buffer. A transformed bitmap can retain the entire original image.
        double scale=Math.Min(1,176d/Math.Max(image.PixelWidth,image.PixelHeight));
        int w=Math.Max(1,(int)(scale*image.PixelWidth)),h=Math.Max(1,(int)(scale*image.PixelHeight));
        var visual=new DrawingVisual();
        using(var canvas=visual.RenderOpen())canvas.DrawImage(image,new Rect(0,0,w,h));
        var thumbnail=new RenderTargetBitmap(w,h,96,96,PixelFormats.Pbgra32);
        thumbnail.Render(visual);thumbnail.Freeze();
        tiles[id]=thumbnail;
    }

    void NativeControls(){
        bool movie=Direct && mode>=2;
        FrameBox.Visibility=Visible(Direct && mode>0);
        ProofLabel.Text=mode switch{1=>"Preview framing",2=>"Preview start and end",_=>"Compare grade on first frame"};
        ProofButton.ToolTip=ProofLabel.Text+"   ·   Ctrl+P";
        AutomationProperties.SetName(ProofButton,ProofLabel.Text);
        Fit.Content=mode==2?"Fit before camera move":"Fit whole picture";
        FramingHint.Visibility=Visible(mode!=3);
        DescribeFraming();
        PromptBlock.Visibility=Tips.Visibility=SeedPanel.Visibility=Visible(!movie);
        Grid.SetColumnSpan(SizeChoicePanel,movie?3:1);
        SegmentWidth.Width=Direct?new GridLength(0):new GridLength(1,GridUnitType.Star);
        SegmentGap.Width=new GridLength(Direct?0:8);
        VideoChoices.Visibility=Visible(movie);
        ChoiceLabel.Text=mode==2?"Camera move":"Color grade";
        OriginalSound.Visibility=Visible(mode==3);
        BatchPanel.Visibility=Visible(Direct && mode<2);
        Fit.Visibility=Visible(Direct && mode is 1 or 2);
        LocalOnly.Visibility=AudioPanel.Visibility=SegmentPanel.Visibility=Visible(!Direct);
        DescribeChoice();
    }
    void TreatmentChanged(object sender,SelectionChangedEventArgs e){
        DescribeChoice();DescribeFraming();DiscardProof();
    }
    bool proof;
    void DiscardProof(){
        if(!proof || updating)return;
        proof=false;
        ClearView();
        if(!busy)Message("Settings changed. Press Ctrl+P for a new preview.");
    }
    async void PreviewVideo(object? sender,RoutedEventArgs? e){
        if(mode==1)await PreviewFraming();
        else await CompareVideo();
    }
    internal async Task CompareVideo(){
        if(!Direct || mode<2 || busy || closing || checking)return;
        try{
            var plan=NativeRequest();
            Busy(true,true,"Cancel preview");
            var ct=operation!.Token;
            PhaseText("Previewing "+plan.Treatment,"Your source stays unchanged.");
            var frames=await Task.Run(async ()=>{
                var pair=await localRenderer.Proof(plan,ct);
                return (Before:Decode(pair.Before),After:Decode(pair.After));
            },ct);
            ct.ThrowIfCancellationRequested();
            ClearView();SessionJobs("");
            proof=true;
            AspectBadge.Visibility=Visibility.Collapsed;
            Output.Source=frames.After;Empty.Visibility=Visibility.Collapsed;
            CompareWith(frames.Before,plan.Motion?"Start":"Original",plan.Motion?"End":"Grade");
            Comparison.Value=50;
            Heading.Text="Preview";
            Summary.Text=plan.Treatment+"   ·   "+(plan.Motion?$"{plan.Width} × {plan.Height}":"First frame");
            Caption.Text="Drag the divider to compare. Generate to save the full video.";
            Caption.ToolTip=Caption.Text;Summary.ToolTip=Summary.Text;
            Message("Preview only. Your video has not been saved.");
        }catch(OperationCanceledException){Message("Preview cancelled.");}
        catch(Exception ex){Message(Error(ex),true);}
        finally{if(busy)Busy(false);}
    }
    void DescribeChoice(){
        if(TreatmentNote==null)return;
        TreatmentNote.Text=(Treatment.SelectedItem as string) switch{
            "Push in"=>"Move from the full frame to 118% at the center.",
            "Pull back"=>"Start at 118% and pull back to the full frame.",
            "Pan left"=>"Slide from the right edge to the left at 118%.",
            "Pan right"=>"Slide from the left edge to the right at 118%.",
            "Hold"=>"Keep the picture still for the entire clip.",
            "Cool shadows"=>"Blue shadows with a hint of blue in the midtones.",
            "Warm film"=>"Warm midtones and highlights with richer color.",
            "Monochrome"=>"Black and white with slightly deeper contrast.",
            "High contrast"=>"Deeper shadows, brighter highlights and vivid color.",
            "Soft fade"=>"Lift the blacks and soften contrast and color.",
            _=>""
        };
    }

    async Task CheckNative(CancellationToken token){
        bool needsModel=mode<2;
        var state=await Task.Run(()=>(Media:localRenderer.HasMedia,Ai:localRenderer.HasAi,
            Model:needsModel?localRenderer.Selected():null),token);
        token.ThrowIfCancellationRequested();
        NativeHealth(state.Media,state.Ai,state.Model);
        if(displayed!=null && displayed.Renderer!="native")ClearView();
        SessionJobs(displayed?.Id??"");
    }
    internal void NativeHealth(bool media,bool ai,InstalledModel? model){
        nativeModel=model;
        reviewed=null;
        connected=media && (mode>=2 || ai && model!=null);
        Lamp.Fill=ColorOf(connected?"Ice":"Warn");
        Connection.Text=connected?"Native   ·   Ready":"Setup needed";
        HealthText.Foreground=ColorOf(connected?"Ice":"Warn");
        HealthText.Text=!media?"Install the verified FFmpeg and FFprobe tools. See the setup guide.":
            mode>=2?"FFmpeg   ·   On this PC only":
            !ai?"Install the local image engine. See the setup guide.":
            model==null?"Open Models to select or download a model.":model.Name+"   ·   On this PC only";
        HealthText.ToolTip=model?.FileName;
        Message(connected?"Ctrl+Enter to render   ·   Saved in Files":"Check the renderer setup above.",!connected);
        UpdateButtons();
    }

    void CheckNativeSource(){
        if(!Direct)throw new TrinityException("Choose Native as the renderer.");
        if(Current.Origin!=null)throw new TrinityException("Choose this result from Files to use it with Native.");
        if(Current.LibrarySource!=null)library.Validate(Current.LibrarySource);
        if(Current.SourceStamp is {} stamp && Stamp(Current.File)!=stamp)
            throw new TrinityException("The source changed. Choose the file again to review it.");
        if(mode>0 && Current.File!="")Upscaler.Input(Current.File);
    }
    internal NativePlan NativeRequest(){
        CheckNativeSource();
        var r=Request();
        int count=mode<2?Batch.SelectedIndex+1:1;
        if(count is <1 or >4 || r.Seed>int.MaxValue-count+1)
            throw new TrinityException("Choose up to four images with a lower starting seed.");
        var plan=new NativePlan(modes[mode],mode<2?r.Prompt:"",mode<2?r.NegativePrompt:"",
            mode>0?Current.File:null,r.Width??512,r.Height??512,r.Seed,r.Steps??20,r.Cfg??7,
            mode==1?Strength.Value/100:.25,r.Frames??48,r.Fps??24,(string)Treatment.SelectedItem,
            OriginalSound.IsChecked==true,Fit.IsChecked==true,mode<2?nativeModel?.FileName??"":"")
            {ExpectedSource=mode>0?Current.ExpectedSource:null};
        plan.Validate();
        return plan;
    }
    void SessionJobs(string id)=>SetJobs(session.Select(e=>e.Result.Job).ToArray(),id);
    NativeResult FindNative(Job job) => drafts.GetResult(job.Id).Result;

    internal async Task RunNative()
    {
        if (busy || closing) return;
        int completed = 0;
        bool cleanupPending = false;
        try
        {
            var input = NativeRequest();
            var original = input.Mode == "image-to-image" ? Current.SourcePreview : null;
            var batch = new RenderBatch(input, input.Still ? Batch.SelectedIndex + 1 : 1, nativeModel);
            batch.Validate();
            nativeBatchActive = true;
            Busy(true, true);
            ShowBatch(batch,0);
            var ct = operation!.Token;
            var output = library.EnsureOutputFolder();
            var report = new Progress<string>(stage =>
            {
                if(stage == NativeRender.CleanupWarning) cleanupPending = true;
                if (!rendering || stopping || finalPreview || operation?.Token != ct) return;
                PhaseText(batch.Plan.Still?"Rendering image":"Rendering video",stage);
            });
            PhaseText("Preparing your render…", "Checking the source and model");
            Message("You can edit the next draft. Esc cancels this render.");

            // The worker owns its streams. The dispatcher owns result selection and thumbnails.
            await Task.Run(async () =>
            {
                await foreach (var result in batch.Run(localRenderer, output, report, ct))
                {
                    var stamp = Stamp(result.File);
                    await Dispatcher.InvokeAsync(async () =>
                    {
                        completed++;
                        cleanupPending |= result.CleanupPending;
                        string? expired = drafts.AddResult(result, stamp, original);
                        if (expired != null) tiles.Remove(expired);
                        // The result has been published. A late cancellation cannot undo it.
                        SessionJobs(displayed?.Id ?? "");
                        if (ct.IsCancellationRequested) return;
                        try
                        {
                            PreviewSaved(completed==batch.Count);
                            await ShowNative(result, ct);
                            SessionJobs(result.Job.Id);
                            if(!stopping && completed<batch.Count)
                            {
                                ShowBatch(batch,completed);
                                PhaseText("Preparing the next image…",$"{completed} saved in Files.");
                            }
                        }
                        catch
                        {
                            ReturnToDraft();
                            throw;
                        }
                    }).Task.Unwrap().ConfigureAwait(false);
                }
            }, ct);
            Message(completed > 1 ? $"Saved {completed} images. Select a preview to compare." :
                "Saved in Files. Save as makes an extra copy.");
        }
        catch (OperationCanceledException)
        {
            Message(completed == 0 ? "Cancelled. Your draft is intact." : $"Stopped. Kept {completed} finished in Files.");
        }
        catch (Exception ex)
        {
            Message(Error(ex) + (completed > 0 ? $" Kept {completed} finished in Files." : ""), true);
        }
        finally
        {
            nativeBatchActive = false;
            if (cleanupPending) Message(Status.Text + " " + NativeRender.CleanupWarning, true);
            if (busy) Busy(false);
        }
    }

    async Task ShowNative(NativeResult result,CancellationToken token){
        using var handle=NativeRender.LockSource(result.File);
        var entry=drafts.GetResult(result.Job.Id);
        var picture=await LibraryPreview.LoadAsync(result.File,1800,token);
        token.ThrowIfCancellationRequested();
        if(!result.Job.Video && picture==null)
            throw new TrinityException("The picture could not be previewed. Open Files to inspect the saved file.");
        var original=entry.ComparisonFor(Current);
        Present(result.Job,picture,original);
        if(picture!=null && !tiles.ContainsKey(result.Job.Id))Tile(result.Job.Id,picture);
        ArrangeStrip();
        if(result.Job.Video){
            Summary.Text+=$"    ·    {result.Info.Seconds:0.##} s    ·    "+(result.Info.Audio==""?"Silent":"With audio");
            Summary.ToolTip=Summary.Text;
        }
        if(!nativeBatchActive)Message(result.Plan.Mode=="image-to-image" && original==null
            ? "Saved edit. Comparison needs the original draft that made it."
            : "Saved in Files. Your original stays unchanged.");
    }

    async void OpenCapture(object? sender,RoutedEventArgs? e){
        if(busy || closing || offscreen)return;
        try{
            var pick=new OpenFileDialog{Title="Extract a frame – Trinity",Filter="MP4 video|*.mp4",AddToRecent=false,DereferenceLinks=false};
            string source;
            MediaStamp? expected=null;
            if(ReferenceEquals(sender,CaptureResult) && displayed is {Video:true, Renderer:"native"}){
                var entry=drafts.GetResult(displayed.Id);
                source=entry.Result.File;
                expected=entry.Stamp;
            }
            else{
                if(pick.ShowDialog(this)!=true)return;
                source=pick.FileName;
            }
            var dialog=new FrameWindow(source,library,expected){Owner=this};
            if(dialog.ShowDialog()==true && dialog.Saved is string file){
                if(dialog.Edit)await OpenSource(file,1);
                else BrowseFiles(file);
            }
        }catch(Exception ex){Message(Error(ex),true);}
    }
}
