using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestNavigation(TrinityClient client,string? output)
    {
        var w=new MainWindow(client,true);
        var modes=w.Modes.Children.OfType<Button>().ToArray();
        Check(modes.Length==4,"four shortcuts");
        foreach(var (width,height) in new[]{(877,578),(895,580),(1025,709),(1072,710),(1096,736),(1180,767),
                 (1280,720),(1366,768),(1440,860),(1536,864),(1919,1079),(3440,1440),(895,580)})
        {
            int selected=width%4;
            Click(modes[selected]);
            Draw(w,width,height,"navigation",width is 877 or 1280 or 3440?output:null);
            Check(Math.Abs(w.Navigation.ActualWidth-Math.Min(width-32,1408))<=1,"workflow rail fits "+width);
            Check(w.History.Visibility==Visibility.Collapsed && w.ReloadJobs.Visibility==Visibility.Visible,
                "empty history can be refreshed");
            Check(w.CanvasAction.ActualWidth>=70 && w.CanvasAction.TranslatePoint(
                new Point(0,w.CanvasAction.ActualHeight),w.CanvasHost).Y<=w.CanvasHost.ActualHeight+1,
                "primary canvas action fits "+width);
            Check(w.WelcomeMark.Visibility==Visibility.Visible,"identity fits even at laptop size");
            if(height>=1079)Check(w.Prompt.Height>=145 && w.WelcomeMark.Width>=140,"tall view adapts");
            for(int i=0;i<modes.Length;i++)
            {
                var button=modes[i];
                FrameworkElement Part(string part)=>(FrameworkElement)button.Template.FindName(part,button);
                bool keys=Part("Shortcut").Visibility==Visibility.Visible;
                Check(keys==(w.Modes.ActualWidth>=928),"workflow shortcut width "+width);
                Check(!keys || ShowsText(Part("Shortcut"),"Ctrl+"+(i+1)),"correct workflow shortcut");
                Check((Part("Underline").Visibility==Visibility.Visible)==(i==selected) &&
                    (AutomationProperties.GetItemStatus(button)=="Selected")==(i==selected),"visual and accessible workflow state agree");
                var label=(StackPanel)button.Content;
                var text=(TextBlock)label.Children[1];
                var end=text.TranslatePoint(new Point(text.ActualWidth,text.ActualHeight),button);
                Check(text.ActualWidth>65 && end.X<=button.ActualWidth-5 && end.Y<=button.ActualHeight-2 &&
                    button.ActualWidth<=322,"workflow words fit at "+width);
            }
        }
        Click(modes[0]);
        Check(w.ExampleButton.Visibility==Visibility.Collapsed && Equals(w.CanvasAction.Content,"Try an example"),
            "single example button");
        Click(w.CanvasAction);
        Check(w.Prompt.Text.Length>0,"canvas example fills draft");
        Click(modes[1]);
        Check(Equals(w.CanvasAction.Content,"Choose a picture") && w.ExampleButton.Visibility==Visibility.Visible,
            "image workflow offers both source and prompt");
        Click(w.ExampleButton);
        Check(w.Prompt.Text.Length>0,"editor example fills edit draft");
        Console.WriteLine("Passed workflow fit, shortcut labels, example actions and navigation across 13 resizes.");
    }
}
