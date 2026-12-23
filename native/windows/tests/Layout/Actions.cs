using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void CheckResultBar(TrinityClient client,string? output)
    {
        var w=new MainWindow(client,true);
        var job=new Job(new string('e',32),"text-to-image","native","completed","Done","Blue horizon",912,576,42,false);
        var frame=Fixture();
        void Present(Job result)
        {
            w.SetJobs([result],result.Id);
            w.Present(result,frame);
        }
        void Inspect(int width,int height,string view,bool save=false)
        {
            Draw(w,width,height,view,save?output:null);
            Check(w.ResultActions.ActualHeight<=43 && w.Commands.ActualHeight<=43,
                "single toolbar row "+width+" "+view+" "+w.ResultActions.ActualHeight);
            foreach(var button in new[]{w.UpscaleResult,w.Refine,w.Restyle,w.Animate,w.CaptureResult,w.MoreActions,w.Save})
            {
                if(button.Visibility!=Visibility.Visible)continue;
                var start=button.TranslatePoint(new Point(),w.ResultActions);
                Check(start.X>=0 && start.X+button.ActualWidth<=w.ResultActions.ActualWidth+1 &&
                    start.Y>=0 && start.Y+button.ActualHeight<=w.ResultActions.ActualHeight+1,
                    button.Name+" action fits at "+width);
            }
        }

        Present(job);
        Inspect(877,578,"compact-actions",true);
        Check(w.History.SelectedItem?.ToString()?.StartsWith("Seed 42")==true,"history identifies the seed first");
        var dropdown=(FrameworkElement)w.History.Template.FindName("DropSurface",w.History);
        Check(dropdown.MinWidth>=380 && w.History.ActualWidth<160,"history list can show details while selection stays compact");
        Check(w.MoreActions.Visibility==Visibility.Visible && w.Refine.Visibility==Visibility.Visible &&
            w.Animate.Visibility==Visibility.Visible && w.CanvasHost.ActualHeight>=235,"primary tools and larger preview");
        void Open()
        {
            Click(w.MoreActions);
            Check(w.ActionsOverlay.Visibility==Visibility.Visible && w.ActionsHost.Child==w.ExtraCommands &&
                w.ExtraCommands.Orientation==Orientation.Vertical,"secondary controls opened");
        }
        Open();
        Inspect(877,578,"more-actions",true);
        foreach(var button in new[]{w.Variation,w.SaveRecipeButton,w.Reuse,w.DismissActions})
        {
            var start=button.TranslatePoint(new Point(),(FrameworkElement)w.Content);
            Check(button.Visibility==Visibility.Visible && button.IsEnabled && start.X>=0 && start.Y>=0 &&
                start.X+button.ActualWidth<=877 && start.Y+button.ActualHeight<=578,"menu contains "+button.Name);
        }
        var escape=new KeyEventArgs(Keyboard.PrimaryDevice,new LayoutInput(),0,Key.Escape){RoutedEvent=Keyboard.PreviewKeyDownEvent};
        w.RaiseEvent(escape);
        Check(escape.Handled && w.ActionsOverlay.Visibility==Visibility.Collapsed,"Escape dismisses actions");
        Open();
        Click(w.DismissActions);
        Check(w.ActionsOverlay.Visibility==Visibility.Collapsed,"dismiss by button");
        Open();
        Click(w.Reuse);
        Check(w.Prompt.Text==job.Prompt && w.Seed.Text=="42" && w.ActionsOverlay.Visibility==Visibility.Collapsed,
            "menu reuses the selected result");
        Open();
        Inspect(1440,860,"full-actions",true);
        Check(w.ActionsOverlay.Visibility==Visibility.Collapsed && w.ExtraCommands.Parent==w.Commands &&
            w.MoreActions.Visibility==Visibility.Collapsed && w.ExtraCommands.Orientation==Orientation.Horizontal,
            "resize restores full toolbar");
        foreach(int width in new[]{877,900,960,990,1010,1030,1050,1060,1080,1100,1130,1160,1200,1350,1440,3440,877})
            Inspect(width,645,"toolbar");
        Open();
        Present(job with{PrivateSource=true});
        Inspect(877,578,"private-actions");
        Check(w.Variation.Visibility==Visibility.Collapsed && w.ActionsOverlay.Visibility==Visibility.Collapsed,"stale menu closed for private result");
        foreach(string engine in new[]{"native","java","local"})
        {
            Present(job with {Mode="image-to-video",Renderer=engine});
            Inspect(877,578,"video-actions-"+engine,true);
            Check(w.Restyle.Visibility==Visibility.Visible && w.Animate.Visibility==Visibility.Collapsed &&
                (w.CaptureResult.Visibility==Visibility.Visible)==(engine=="native"),"video commands "+engine);
        }
        Console.WriteLine("Passed compact result actions, selection changes, menu, Escape, reuse, resizing and video choices.");
    }
}
