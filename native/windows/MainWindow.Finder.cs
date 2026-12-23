using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;

namespace TrinityNative;

public partial class MainWindow
{
    internal sealed record ToolItem(string Title,string Hint,string Shortcut,string Icon,string Keywords,Func<Task> Open)
    {
        internal bool Matches(string[] words)
        {
            var text=$"{Title} {Hint} {Shortcut} {Keywords}";
            return words.All(word=>text.Contains(word,StringComparison.OrdinalIgnoreCase));
        }
    }

    IInputElement? beforeFinder;
    ToolItem[] tools=[];
    internal Task FinderWork {get;private set;}=Task.CompletedTask;
    bool Finding=>FinderOverlay.Visibility==Visibility.Visible;

    IEnumerable<ToolItem> AvailableTools()
    {
        ToolItem Choice(string title,string hint,string shortcut,string glyph,string words,Action action)
            =>new(title,hint,shortcut,glyph,words,()=>{action();return Task.CompletedTask;});

        yield return new("Text to image","Create a picture from a description.","Ctrl+1","\uE91B","generate draw art photo prompt",()=>ChooseWorkflow(0));
        yield return new("Image to image","Edit a picture while keeping the original.","Ctrl+2","\uE70F","refine change redraw photo",()=>ChooseWorkflow(1));
        yield return new("Image to video","Animate a picture with a camera move.","Ctrl+3","\uE714","pan zoom movie still photo",()=>ChooseWorkflow(2));
        yield return new("Video to video","Change the colors and style of a video.","Ctrl+4","\uE8B2","restyle colour grade film clip",()=>ChooseWorkflow(3));
        yield return Choice("Files","Browse saved pictures and videos, labels and favorites.","Ctrl+G","\uE8B7","star library gallery import favorite folder",()=>OpenFiles(null,null));
        yield return Choice("Upscale","Enlarge a picture or video and save a new copy.","Ctrl+U","\uE740","bigger resolution scale sharpen 2x 4x",()=>OpenUpscale(null,null));
        yield return Choice("Extract frame","Save a single frame from an MP4 as a picture.","Ctrl+F","\uE722","snapshot capture screen grab video",()=>OpenCapture(null,null));
        yield return Choice("Models","Choose a local image model or manage downloads.","Ctrl+M","\uE896","check install checkpoint verify",()=>OpenModels(null,null));
        yield return Choice("Open recipe","Load a saved prompt and settings.","Ctrl+R","\uE8E5","import reuse json",()=>OpenRecipe(null,null));
        if(mode!=0)
            yield return Choice("Choose source",mode==3?"Pick a video on this PC.":"Pick a picture on this PC.","Ctrl+O","\uE8E5","open input replace file",()=>ChooseSource(null,null));
        if(Output.Source!=null)
            yield return Choice("Inspect preview","Zoom in and pan across the picture on the canvas.","Ctrl+I","\uE8A3","view details pixels",()=>InspectPreview(null,null));
        if(displayed!=null || proof)
            yield return Choice("Back to draft","Return to your current settings and source.","Ctrl+D","\uE7A7","editor",()=>ShowDraft(null,null));
        if(displayed is {Completed:true})
            yield return Choice("Save a copy","Choose a new name or folder for the result.","Ctrl+S","\uE74E","export save as",()=>SaveResult(null,null));
        if(displayed is {Renderer:"native",Completed:true})
            yield return Choice("Save recipe","Keep the result’s settings and prompt for reuse.","Ctrl+Shift+S","\uE792","export json",()=>SaveRecipe(null,null));
        if(drafts.CanSwap)
            yield return Choice("Swap drafts","Switch to the previous draft for this workflow.","Ctrl+Shift+D","\uE7A7","undo redo restore previous",()=>SwapDraft(this,new RoutedEventArgs()));
        if(Empty.Visibility==Visibility.Visible && RainButton.Visibility==Visibility.Visible)
            yield return Choice(Rain.Paused?"Resume rain":"Pause rain","Change the motion of the blue letters.","Ctrl+Shift+M","\uE7F4","matrix animation background",()=>ToggleRain(this,new RoutedEventArgs()));
        yield return Choice("Native setup","Check which tools and models are available on this PC.","F6","\uE713","installation offline missing help",()=>OpenSetup(null,null));
        yield return Choice("Refresh","Check the renderer and reload recent work.","F5","\uE72C","engine connection reconnect",()=>Check(null,null));
    }

    async Task ChooseWorkflow(int target)
    {
        if(target==mode)ShowDraft(null,null);
        else await Switch(target);
    }

    void OpenFinder(object? sender,RoutedEventArgs? e)
    {
        if(busy || closing || Finding || ClosePrompt.Visibility==Visibility.Visible)return;
        CloseActions(false);
        beforeFinder=Keyboard.FocusedElement;
        tools=AvailableTools().ToArray();
        FinderOverlay.Visibility=Visibility.Visible;
        FindQuery.Clear();
        FilterTools();
        FindQuery.Focus();
    }

    void UpdateSearch(object sender,TextChangedEventArgs e)
    {
        if(FinderOverlay!=null && Finding)FilterTools();
    }

    void FilterTools()
    {
        var words=FindQuery.Text.Split((char[]?)null,StringSplitOptions.RemoveEmptyEntries);
        var results=tools.Where(item=>item.Matches(words)).ToArray();
        FinderHint.Visibility=Visible(FindQuery.Text.Length==0);
        ClearToolQuery.Visibility=Visible(FindQuery.Text.Length>0);
        FinderPanel.Height=results.Length==0?274:Math.Min(520,158+results.Length*54);
        NoTools.Visibility=Visible(results.Length==0);
        FindResults.ItemsSource=results;
        FindResults.SelectedIndex=results.Length==0?-1:0;
        if(results.Length>0)FindResults.ScrollIntoView(results[0]);
        ToolCount.Text=results.Length==1?"1 tool":$"{results.Length} tools";
    }

    void CloseFinder(bool restore=true)
    {
        if(!Finding)return;
        FinderOverlay.Visibility=Visibility.Collapsed;
        FindResults.ItemsSource=null;
        tools=[];
        FindQuery.Clear();
        if(restore && beforeFinder is UIElement {IsVisible:true,IsEnabled:true} prior)prior.Focus();
        else if(restore)FindTools.Focus();
        beforeFinder=null;
    }

    void ExitSearch(object sender,RoutedEventArgs e)=>CloseFinder();
    void ClearFinder(object sender,RoutedEventArgs e){FindQuery.Clear();FindQuery.Focus();}
    void FinderOutside(object sender,MouseButtonEventArgs e)
    {
        if(e.OriginalSource==FinderOverlay){e.Handled=true;CloseFinder();}
    }

    void PickTool(object sender,MouseButtonEventArgs e)
    {
        if(sender is ListBoxItem {IsSelected:true,Content:ToolItem item} && Finding){
            e.Handled=true;
            FinderWork=ActivateTool(item);
        }
    }

    async Task ActivateTool(ToolItem item)
    {
        CloseFinder();
        if(busy || closing)return;
        try{await item.Open();}
        catch(Exception ex){Message(Error(ex),true);}
    }

    internal bool FinderKey(Key key)
    {
        if(!Finding)return false;
        if(key==Key.Escape){CloseFinder();return true;}
        if(key==Key.Enter){
            if(ExitFinder.IsKeyboardFocused)CloseFinder();
            else if(ClearToolQuery.IsKeyboardFocused)ClearFinder(this,new RoutedEventArgs());
            else if(FindResults.SelectedItem is ToolItem tool)FinderWork=ActivateTool(tool);
            return true;
        }
        if(key is not (Key.Down or Key.Up))return false;
        int count=FindResults.Items.Count;
        if(count>0){
            FindResults.SelectedIndex=(FindResults.SelectedIndex+(key==Key.Down?1:-1)+count)%count;
            FindResults.ScrollIntoView(FindResults.SelectedItem);
            FindQuery.Focus();
        }
        return true;
    }
}
