using System.Windows;
using System.Windows.Automation;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    bool finalPreview;
    string cancelAction="Cancel render";

    internal void Busy(bool value,bool job=false,string cancel="Cancel render")
    {
        if(value){CloseActions(false);CloseFinder(false);Detail.Close();HideSetup(null,null);}
        busy=value;
        rendering=value && job;
        cancelAction=cancel;
        finalPreview=false;
        WelcomePanel.Visibility=Visible(!value);
        NextDraft.Visibility=Visible(value && nativeBatchActive);
        BusyScreen.Visibility=Bar.Visibility=Visible(value);
        Bar.IsIndeterminate=value && SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        RenderCount.Text=value ? "Trinity Studio" : "";
        RunningPlan.Text="";
        PlanRow.Visibility=Visibility.Collapsed;
        if(value)
        {
            ++epoch;
            inspect?.Cancel();
            checking=false;
            inspect=null;
            watch.Restart();
            Elapsed.Text="00:00:00";
            clock.Start();
            operation=CancellationTokenSource.CreateLinkedTokenSource(lifetime.Token);
            FitProgress();
        }
        else
        {
            clock.Stop();
            watch.Stop();
            stopping=false;
            activeId=null;
            operation?.Dispose();
            operation=null;
            FinishExitRequest();
        }
        UpdateButtons();
    }

    internal void PhaseText(string text,string description="")
    {
        // Report stage changes separately from the unannounced elapsed timer.
        if(Phase.Text!=text)Phase.Text=text;
        PhaseDetail.Text=Short(description,175);
        PhaseDetail.Visibility=Visible(PhaseDetail.Text.Length>0);
        AutomationProperties.SetName(Bar,text);
        FitProgress();
    }

    void FitProgress()
    {
        if(!busy)return;
        bool overPicture=Empty.Visibility!=Visibility.Visible;
        bool compact=overPicture || CanvasHost.ActualHeight<310;
        bool tight=CanvasHost.ActualHeight<205;
        BusyScreen.VerticalAlignment=overPicture?VerticalAlignment.Bottom:VerticalAlignment.Center;
        BusyScreen.Margin=new Thickness(tight?6:14);
        BusyScreen.Padding=compact?new Thickness(13,9,13,9):new Thickness(20,17,20,17);
        BusyScreen.MaxWidth=overPicture?620:500;
        Phase.FontSize=compact?16:21;
        Phase.Margin=new Thickness(0,compact?4:9,0,0);
        PhaseDetail.MaxHeight=tight?19:compact?38:57;
        PlanRow.Visibility=Visible(RunningPlan.Text.Length>0 && CanvasHost.ActualHeight>=154);
        PlanRow.Margin=new Thickness(0,compact?6:12,0,0);
        PlanRow.Padding=new Thickness(0,compact?5:10,0,0);
    }

    // Never read mutable editor fields to describe a render already in flight.
    internal void ShowBatch(RenderBatch batch,int index)
    {
        var plan=batch.Plan;
        RenderCount.Text=batch.Count>1?$"Image {index+1} of {batch.Count}":plan.Still?"Image on this PC":"Video on this PC";
        string size=$"{plan.Width} × {plan.Height}";
        RunningPlan.Text=plan.Still?$"{size}   ·   {plan.Steps} steps"+(plan.Seed is int seed?$"   ·   Seed {seed+index}":""):
            plan.Motion?$"{size}   ·   {plan.Frames} frames   ·   {plan.Fps} fps":
            plan.Treatment+"   ·   "+(plan.KeepAudio?"Keep available audio":"Muted");
        FitProgress();
    }

    internal void ShowSubmission(RenderRequest job)
    {
        RenderCount.Text="Trinity 2.81";
        List<string> details=[];
        if(job.Width!=null && job.Height!=null)details.Add($"{job.Width} × {job.Height}");
        if(job.Steps!=null)details.Add($"{job.Steps} steps");
        if(job.Fps!=null)details.Add($"{job.Fps} fps");
        if(job.Seed!=null)details.Add($"Seed {job.Seed}");
        RunningPlan.Text=string.Join("   ·   ",details);
        FitProgress();
    }

    internal void PreviewSaved(bool last)
    {
        if(!busy || stopping)return;
        finalPreview=last;
        if(last)UpdateButtons();
        PhaseText("Opening result…",last?"Saved. Stopping the preview keeps your file.":"Saved. The next image follows this preview.");
    }
}
