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
        foreach(var (width,height) in new[]{(877,578),(895,580),(1280,720),(1360,864),(3440,1440)})
        {
            for(int i=0;i<4;i++){
                Click(w.NextIdea);
                Draw(w,width,height,"idea",i==3?output:null);
                Check(w.IdeaPosition.Text.Contains($"{i+1:00} / 04") && w.Prompt.Text.Length==0 &&
                    Equals(w.CanvasAction.Content,"Use this prompt"),"browse without changing the draft");
                foreach(var part in new FrameworkElement[]{w.PreviousIdea,w.NextIdea,w.Invitation,w.WelcomeMark,w.IdeaNumber}){
                    var bounds=new Rect(part.TranslatePoint(new Point(),w.CanvasHost),part.RenderSize);
                    Check(new Rect(w.CanvasHost.RenderSize).Contains(bounds) && bounds.Width>0 && bounds.Height>0,
                        $"example {part.Name} fits at {width}, {bounds} in {w.CanvasHost.RenderSize}");
                }
            }
        }
        Click(w.NextIdea);
        Check(w.Welcome.Text=="Cosmic drift","next wraps");
        var previous=new System.Windows.Input.KeyEventArgs(System.Windows.Input.Keyboard.PrimaryDevice,
            new LayoutInput(),0,System.Windows.Input.Key.Left){RoutedEvent=System.Windows.Input.Keyboard.KeyDownEvent};
        w.NextIdea.RaiseEvent(previous);
        Check(previous.Handled && w.Welcome.Text=="Glass garden","keyboard wraps backwards");
        Click(w.PreviousIdea);
        var preview=w.Invitation.Text;
        Click(w.CanvasAction);
        Check(w.Prompt.Text==preview && preview.Contains("lighthouse"),"use the previewed prompt");
        Click(w.PreviousIdea);
        Click(w.CanvasAction);
        Check(w.Prompt.Text==preview,"declining replacement keeps the edit");
        w.Prompt.Clear();
        Click(modes[1]);
        Check(w.IdeaNumber.Visibility==Visibility.Collapsed && w.NextIdea.Visibility==Visibility.Collapsed &&
            w.PreviousIdea.Visibility==Visibility.Collapsed,"source workflows reserve the canvas for files");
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
