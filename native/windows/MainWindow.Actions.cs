using System.Windows;
using System.Windows.Automation;
using System.Windows.Controls;
using System.Windows.Input;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    static string JobTitle(Job job)
    {
        string kind=job.Video?"Video":"Image";
        if(!job.Completed)return $"{job.Status}   ·   {kind}   ·   {Short(job.Prompt,52)}";
        if(job.Renderer=="native" && job.Video)
            return $"{job.Width} × {job.Height}   ·   MP4   ·   {Short(job.Prompt,52)}";
        return $"Seed {job.Seed}   ·   {kind}   ·   {Short(job.Prompt,52)}";
    }

    void ResultBarResized(object sender,SizeChangedEventArgs e)
    {
        if(!e.WidthChanged)return;
        CloseActions(false);
        ArrangeActions();
    }

    void ArrangeActions()
    {
        if(displayed==null || ResultActions.ActualWidth<=0)return;
        double width=ResultActions.ActualWidth;
        Refine.Content=width<550?"Refine":"Refine image";
        Refine.ToolTip="Use this picture as the source for an edit";
        if(displayed.Renderer=="native" && displayed.Video)
        {
            Restyle.Content=width<520?"Grade":"Grade video";
            CaptureResult.Content=width<520?"Frame":"Extract frame";
        }

        // Measure the actual localized labels. Preserve the same command objects,
        // availability, accelerators and click handlers in the tray and the bar.
        double Required(Button button)
        {
            if(button.Visibility!=Visibility.Visible)return 0;
            button.Measure(new Size(double.PositiveInfinity,double.PositiveInfinity));
            return button.DesiredSize.Width;
        }
        Button[] primary=[UpscaleResult,Refine,Animate,Restyle,CaptureResult,Save];
        double extra=ExtraCommands.Children.OfType<Button>().Sum(Required);
        bool compact=extra>0 && primary.Sum(Required)+extra+4>width;
        ExtraCommands.Visibility=Visible(!compact);
        MoreActions.Visibility=Visible(compact);
    }

    void ShowActions(object sender,RoutedEventArgs e)
    {
        if(busy || closing || displayed==null || MoreActions.Visibility!=Visibility.Visible ||
            ActionsOverlay.Visibility==Visibility.Visible)return;
        var first=ExtraCommands.Children.OfType<Button>().FirstOrDefault(b=>b.Visibility==Visibility.Visible && b.IsEnabled);
        if(first==null)return;
        Commands.Children.Remove(ExtraCommands);
        ExtraCommands.Orientation=Orientation.Vertical;
        ActionsHost.Child=ExtraCommands;
        ExtraCommands.Visibility=Visibility.Visible;
        // Anchor above the menu button. The backdrop takes outside clicks without
        // activating a second command in the editor.
        var edge=MoreActions.TranslatePoint(new Point(MoreActions.ActualWidth,0),(FrameworkElement)Content);
        var root=(FrameworkElement)Content;
        ActionsCard.Margin=new Thickness(0,0,Math.Max(12,root.ActualWidth-edge.X),Math.Max(12,root.ActualHeight-edge.Y+8));
        ActionsOverlay.Visibility=Visibility.Visible;
        AutomationProperties.SetItemStatus(MoreActions,"Expanded");
        first.Focus();
    }

    void DismissActionsOutside(object sender,MouseButtonEventArgs e)
    {
        if(e.OriginalSource!=ActionsOverlay)return;
        e.Handled=true;
        CloseActions();
    }

    void DismissResultActions(object sender,RoutedEventArgs e)=>CloseActions();

    void CloseActions(bool restoreFocus=true)
    {
        if(ActionsOverlay.Visibility!=Visibility.Visible)return;
        ActionsOverlay.Visibility=Visibility.Collapsed;
        ActionsHost.Child=null;
        ExtraCommands.Orientation=Orientation.Horizontal;
        ExtraCommands.Visibility=Visibility.Collapsed;
        Commands.Children.Insert(Commands.Children.IndexOf(MoreActions),ExtraCommands);
        AutomationProperties.SetItemStatus(MoreActions,"Collapsed");
        if(restoreFocus)MoreActions.Focus();
    }
}
