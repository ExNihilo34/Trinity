using System.Windows;
using System.Windows.Automation;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void InspectProgress(TrinityClient client,string? output)
    {
        var w=new MainWindow(client,true);
        void Inspect(int width,int height,string scene)
        {
            Draw(w,width,height,scene,output);
            var box=w.BusyScreen;
            var where=box.TranslatePoint(new Point(),w.CanvasHost);
            Check(where.X>=0 && where.Y>=0 && where.X+box.ActualWidth<=w.CanvasHost.ActualWidth+1 &&
                where.Y+box.ActualHeight<=w.CanvasHost.ActualHeight+1,"progress within canvas "+scene+" "+width);
            foreach(var part in new[]{w.Elapsed,w.RenderCount,w.Phase,w.PhaseDetail,w.RunningPlan})
            {
                var end=part.TranslatePoint(new Point(part.ActualWidth,part.ActualHeight),box);
                Check(part.ActualWidth>42 && end.X<=box.ActualWidth && end.Y<=box.ActualHeight,
                    part.Name+" within progress card at "+width);
            }
        }
        w.Busy(true,true);
        var request=new RenderRequest{Width=640,Height=384,Steps=24,Seed=0};
        w.ShowSubmission(request);
        w.PhaseText("Waiting in queue",new string('A',240));
        Check(w.Form.IsEnabled==false && w.NextDraft.Visibility==Visibility.Collapsed &&
            w.RenderCount.Text=="Trinity 2.81" && w.RunningPlan.Text.Contains("Seed 0"),"service settings locked");
        Check(AutomationProperties.GetName(w.Bar)=="Waiting in queue" &&
            AutomationProperties.GetName(w.Generate)=="Cancel render","stage and action accessibility");
        Inspect(877,578,"service-queue");
        w.PreviewSaved(true);
        Check(w.ActionText.Text=="Stop preview" && AutomationProperties.GetName(w.Generate)=="Stop preview",
            "after publication the action only stops preview");
        w.AskToClose();
        Draw(w,895,580,"close-preview",output);
        Check(w.CloseExplanation.Text.Contains("already saved"),"explain completed file");
        Click(w.ContinueWork);
        w.Busy(false);
        Check(w.Form.IsEnabled && w.PlanRow.Visibility==Visibility.Collapsed,"plan cleared");
        w.Busy(true);
        Check(w.RunningPlan.Text=="" && w.NextDraft.Visibility==Visibility.Collapsed,"no stale work details");
        w.PhaseText("Saving a copy…");
        Check(w.PhaseDetail.Visibility==Visibility.Collapsed,"no empty second line");
        w.Busy(false);

        var job=new Job(new string('e',32),"text-to-image","local","completed","Done","Blue horizon",912,576,42,true);
        w.SetJobs([job],job.Id);
        w.Present(job,Fixture());
        w.Busy(true,true);
        var batch=new RenderBatch(new NativePlan("text-to-image",Seed:99,Steps:25),3,null);
        w.ShowBatch(batch,1);
        w.PhaseText("Rendering image","Checking the result…");
        Check(w.RenderCount.Text=="Image 2 of 3" && w.RunningPlan.Text.Contains("Seed 100"),"batch index and actual seed");
        Inspect(895,580,"busy-preview");
        Inspect(1360,860,"busy-preview");
        Inspect(3440,1370,"busy-preview");
        w.Busy(false);
        Check(w.Save.IsEnabled && w.Output.Source!=null,"retained preview available");
        Console.WriteLine("Passed service queue, progress, elapsed label, published preview, batch snapshot and action checks.");
    }
}
