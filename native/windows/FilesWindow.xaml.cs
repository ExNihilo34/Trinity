using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

public partial class FilesWindow : Window
{
    internal sealed class Tile(LibraryFile file) : INotifyPropertyChanged
    {
        public LibraryFile File {get;}=file;
        public string Format=>File.Video?"▶  MP4":Path.GetExtension(File.Name)[1..].ToUpperInvariant();
        public string Star=>(File.Favorite,File.JavaFavorite) switch{
            (true,true)=>"★ Both", (true,false)=>"★ Native", (false,true)=>"★ Java", _=>""
        };
        public string FavoriteStatus=>(File.Favorite,File.JavaFavorite) switch{
            (true,true)=>"Favorite in Native and Java",
            (true,false)=>"Native favorite",
            (false,true)=>"Java favorite (read-only)", _=>""
        };
        public string Icon=>File.Video?"\uE714":"\uE91B";
        public string Date=>File.ModifiedUtc.ToLocalTime().ToString("MMM d, yyyy  ·  h:mm tt");
        public event PropertyChangedEventHandler? PropertyChanged;
        public BitmapSource? Thumbnail {
            get;
            set{field=value;PropertyChanged?.Invoke(this,new(nameof(Thumbnail)));}
        }
    }

    const int PageSize=24;
    readonly TrinityClient client;
    readonly MediaLibrary library;
    readonly string? initial;
    readonly int target;
    readonly CancellationTokenSource lifetime=new();
    readonly SemaphoreSlim loaders=new(2);
    // Keep only the current and previous page's worth of small images in this window.
    internal readonly record struct PreviewKey(string Path,string Identity,long Size,DateTime ModifiedUtc);
    readonly Dictionary<PreviewKey,BitmapSource> thumbnails=new();
    readonly Queue<PreviewKey> thumbnailOrder=new();
    internal static PreviewKey ImageKey(LibraryFile item)=>new(item.FullPath,item.Identity,item.Size,item.ModifiedUtc);
    PreviewKey lastKey;
    LibraryPreview.Decoded? lastImage;
    CancellationTokenSource? thumbs,preview,copy;
    Task<LibraryPreview.Decoded?>? selectedPreview;
    IReadOnlyList<LibraryFile> files=[];
    List<LibraryFile> matches=[];
    int page;
    bool updating=true,scanning;
    internal LibraryFile? Selected=>(Gallery.SelectedItem as Tile)?.File;
    bool Editing=>LabelEditor.Visibility==Visibility.Visible;
    bool notesPaused;
    bool OfflineTest=>Application.Current is App {LayoutOnly:true};
    static Visibility Show(bool yes)=>yes?Visibility.Visible:Visibility.Collapsed;

    internal FilesWindow(TrinityClient client,MediaLibrary library,string? select=null,int target=0)
    {
        this.client=client;this.library=library;initial=select;this.target=target;
        WriteNote=library.Update;
        InitializeComponent();
        Viewer.Browse+=BrowseFile;
        App.PlaceCheckWindow(this);
        Width=Math.Min(1450,SystemParameters.WorkArea.Width*.9);
        Height=Math.Min(980,SystemParameters.WorkArea.Height*.9);
        Kind.ItemsSource=new[]{"All media","Images","Videos"};
        Kind.SelectedIndex=target==3?2:target==0?0:1;
        Sort.ItemsSource=new[]{"Newest first","Oldest first","Name A–Z","Largest first"};
        Sort.SelectedIndex=0;
        if(target==2){
            Animate.Style=(Style)FindResource("Primary");
            Edit.Style=(Style)FindResource(typeof(Button));
        }
        updating=false;
    }

    async void Opened(object sender,RoutedEventArgs e)=>await Reload(initial);
    async void RefreshFiles(object? sender,RoutedEventArgs? e)=>await Reload(Selected?.FullPath);
    void Message(string text,bool warning=false){
        Notice.Text=text;
        Notice.Foreground=(Brush)FindResource(warning?"Warn":"Soft");
    }
    void Failure(Exception ex)=>Message(ex is TrinityException?ex.Message:
        "Could not access that file. Check the folder and permissions, then refresh.",true);
    void Interactive(bool enabled){
        Filters.IsEnabled=Refresh.IsEnabled=Reset.IsEnabled=enabled;
        FirstCopy.IsEnabled=enabled && !Filtering;
        Locations.IsEnabled=LabelEditor.IsEnabled=Add.IsEnabled=Gallery.IsEnabled=Details.IsEnabled=Pager.IsEnabled=enabled && !Filtering;
    }

    async Task Reload(string? select,bool reset=false)
    {
        if(SavingNote || scanning || copy!=null)return;
        if(Filtering){filtering!.Cancel();SetFiltering(null);}
        scanning=true;Interactive(false);
        Message("Checking Trinity’s output folders…");
        var token=lifetime.Token;
        try{
            var scan=await Task.Run(()=>library.ScanWithStatus(token),token);
            if(token.IsCancellationRequested)return;
            DisplayScan(scan,select,reset);
            await FilterWork;
        }catch(OperationCanceledException) when(token.IsCancellationRequested){}
        catch(Exception ex){
            EmptyTitle.Text="Could not open Files";
            Failure(ex);
        }finally{
            scanning=false;Interactive(true);
        }
    }

    internal void DisplayScan(LibrarySnapshot scan,string? select=null,bool reset=false)
    {
        bool repeated=notesPaused && scan.SkippedNativeCatalog;
        notesPaused=scan.SkippedNativeCatalog;
        Star.IsEnabled=LabelButton.IsEnabled=!notesPaused;
        bool java=scan.SkippedJavaCatalogs>0;
        CatalogWarning.Visibility=Show(notesPaused || java);
        CatalogReason.Text=(repeated,notesPaused,java) switch
        {
            (true,_,_)=>"Labels and favorites still unavailable. Keep media-library.json safe. See the Files guide for recovery steps.",
            (_,true,true)=>"Labels and favorites unavailable. Close other copies of Trinity and retry. You can still browse your media.",
            (_,true,_)=>"Native labels and favorites unavailable. Close other copies of Trinity and retry. You can still browse your media.",
            (_,_,true)=>"Some Java favorites are unavailable. Close the older studio, then retry. Native favorites still work.",
            _=>""
        };
        Display(scan.Files,select,reset);
    }

    internal void Display(IReadOnlyList<LibraryFile> list,string? select=null,bool reset=false){
        thumbnails.Clear();thumbnailOrder.Clear();lastImage=null;
        files=list;
        RecheckLabel();
        updating=true;
        var previous=Release.SelectedItem as string;
        Release.ItemsSource=files.Select(x=>x.Version).Distinct().OrderByDescending(x=>Version.TryParse(x,out var v)?v:null)
            .Select(x=>"v"+x).Prepend("All versions").ToArray();
        Release.SelectedItem=previous;
        if(Release.SelectedIndex<0)Release.SelectedIndex=0;
        if(reset)ClearFilters();
        updating=false;
        Filter(select);
    }
    void ClearFilters(){
        Query.Clear();Favorites.IsChecked=false;Kind.SelectedIndex=Release.SelectedIndex=Sort.SelectedIndex=0;
    }
    void ResetFilters(object sender,RoutedEventArgs e){
        updating=true;ClearFilters();updating=false;Filter(null);
    }
    void ClearQuery(object sender,RoutedEventArgs e){Query.Clear();Query.Focus();}
    void FilterChanged(object sender,RoutedEventArgs e){
        // Changing sort order starts on its first page, even when a previous selection moves to the last.
        if(!updating)Filter(ReferenceEquals(sender,Sort)?null:Selected?.FullPath,ReferenceEquals(sender,Query));
    }
    void ChangePage(object sender,RoutedEventArgs e){
        page+=ReferenceEquals(sender,Next)?1:-1;
        ShowPage(0);
    }
    void ResizeTiles(object sender,SizeChangedEventArgs e){
        double width=Math.Max(140,Gallery.ActualWidth-Math.Max(20,SystemParameters.VerticalScrollBarWidth)-5);
        Gallery.Tag=Math.Floor(width/Math.Max(1,Math.Floor(width/168)))-10;
        RevealSelectionAfterLayout();
    }
    void TileResized(object sender,SizeChangedEventArgs e){
        // Template bindings can update after the surrounding ListBox has
        // finished resizing. Scroll only after the selected card itself fits.
        if(sender is ListBoxItem {IsSelected:true} && e.WidthChanged)RevealSelectionAfterLayout();
    }
    void RevealSelectionAfterLayout(){
        Gallery.LayoutUpdated-=RevealTile;
        if(Gallery.SelectedItem!=null)Gallery.LayoutUpdated+=RevealTile;
    }
    void RevealTile(object? sender,EventArgs e){
        Gallery.LayoutUpdated-=RevealTile;
        if(Gallery.SelectedItem==null || Gallery.ActualHeight<=0)return;
        if(Gallery.ItemContainerGenerator.ContainerFromItem(Gallery.SelectedItem) is ListBoxItem card)
        {
            if(Gallery.Tag is double width && Math.Abs(width-card.ActualWidth)>1)return;
            card.BringIntoView();
        }
        else Gallery.ScrollIntoView(Gallery.SelectedItem);
    }
    void ShowPage(int index){
        Cancel(ref thumbs);
        Cancel(ref preview);
        var tiles=matches.Skip(page*PageSize).Take(PageSize).Select(f=>new Tile(f)).ToArray();
        foreach(var tile in tiles)
            if(thumbnails.TryGetValue(ImageKey(tile.File),out var saved))tile.Thumbnail=saved;
        string images=matches.Count-videos==1?"1 image":$"{matches.Count-videos:N0} images";
        Totals.Text=images+(videos==1?"   ·   1 video":$"   ·   {videos:N0} videos")+
            (matches.Count==files.Count?"":$"   ·   {files.Count:N0} total");
        Pager.Visibility=Show(matches.Count>PageSize);
        Previous.IsEnabled=page>0;
        Next.IsEnabled=(page+1)*PageSize<matches.Count;
        PageCount.Text=$"Page {page+1} of {(matches.Count+PageSize-1)/PageSize}";
        Empty.Visibility=Show(tiles.Length==0);
        Inspector.Visibility=Show(tiles.Length!=0);
        Grid.SetColumnSpan(MediaPane,tiles.Length==0?3:1);
        EmptyTitle.Text=files.Count==0?"No saved files yet":"No matching files";
        EmptyHint.Text=files.Count==0?"Save a result in Trinity or bring in a picture or video. Your original stays where it is.":"Try a different name, date or media type.";
        EmptyIcon.Text=files.Count==0?"\uE8B7":"\uE721";
        FirstCopy.Visibility=Show(files.Count==0);
        Reset.Visibility=Show(files.Count>0);
        Gallery.ItemsSource=tiles;
        Details.Visibility=Show(tiles.Length!=0);
        Message(tiles.Length==0?"Your pictures and videos stay on this PC.":"Browse saved results from this PC. Choose a file to continue in another tool.");
        if(tiles.Length==0)return;
        Gallery.SelectedIndex=index;
        RevealSelectionAfterLayout();
        if(OfflineTest)return;
        thumbs=new();
        foreach(var tile in tiles)
            if(tile.Thumbnail==null)_=LoadTile(tile,ReferenceEquals(tile,Gallery.SelectedItem)?selectedPreview:null,thumbs.Token);
    }

    static void Cancel(ref CancellationTokenSource? source){
        source?.Cancel();source?.Dispose();source=null;
    }
    async Task LoadTile(Tile tile,Task<LibraryPreview.Decoded?>? shared,CancellationToken ct){
        try{
            // A quick series of keystrokes should not launch media tools on each intermediate result.
            await Task.Delay(140,ct);
            BitmapSource? image=null;
            if(shared!=null){
                try{
                    var full=await shared;
                    if(full==null)return;
                    image=await Task.Run(()=>LibraryPreview.Thumbnail(full.Image,360,ct),ct);
                }catch(OperationCanceledException) when(!ct.IsCancellationRequested){
                    // A different item was selected. This tile remains on the same page.
                }
            }
            if(image==null){
                await loaders.WaitAsync(ct);
                try{
                    library.Validate(tile.File);
                    image=await LibraryPreview.LoadAsync(tile.File.FullPath,360,ct);
                }finally{loaders.Release();}
            }
            if(ct.IsCancellationRequested || image==null)return;
            library.Validate(tile.File);
            if(thumbnails.Count>=PageSize*2)thumbnails.Remove(thumbnailOrder.Dequeue());
            var key=ImageKey(tile.File);
            thumbnailOrder.Enqueue(key);
            thumbnails[key]=image;
            tile.Thumbnail=image;
        }catch(OperationCanceledException){}
        catch(TrinityException){} // A stale file will be rechecked before any action.
    }

    internal Task BrowseWork {get;private set;}=Task.CompletedTask;
    int CurrentIndex=>page*PageSize+Gallery.SelectedIndex;
    void InspectPicture(object? sender,RoutedEventArgs? e){
        if(SavingNote || Filtering || copy!=null || scanning || Deciding || Viewer.Opened ||
            Selected is not {} item || InspectFile.Visibility!=Visibility.Visible ||
            Picture.Source is not BitmapSource image)return;
        Viewer.Open(image,item.Title);
        Viewer.Position(CurrentIndex,matches.Count);
    }
    void BrowseFile(int offset){
        int next=CurrentIndex+offset;
        if(!Viewer.Opened || next<0 || next>=matches.Count)return;
        int nextPage=next/PageSize;
        if(nextPage==page)Gallery.SelectedIndex=next%PageSize;
        else{
            page=nextPage;
            ShowPage(next%PageSize);
        }
        RevealSelectionAfterLayout();
    }
    async void SelectionChanged(object sender,SelectionChangedEventArgs e){
        Cancel(ref preview);
        selectedPreview=null;
        Picture.Source=null;
        Picture.Visibility=Visibility.Visible;
        InspectFile.Visibility=Visibility.Collapsed;
        Details.Visibility=Show(Selected!=null);
        if(Selected is not LibraryFile item)return;
        FileTitle.Text=item.Title;FileTitle.ToolTip=item.Title;
        Star.Content=item.Favorite?"★":"☆";
        string action=notesPaused?"Native favorites unavailable":item.Favorite?"Remove from Native favorites":"Add to Native favorites";
        Star.ToolTip=action+"   ·   Space in the gallery";
        System.Windows.Automation.AutomationProperties.SetName(Star,action);
        Star.Foreground=item.Favorite?Brushes.Gold:(Brush)FindResource("Soft");
        JavaNote.Visibility=Show(item.JavaFavorite);
        PlayButton.Visibility=Restyle.Visibility=Show(item.Video);
        Animate.Visibility=Edit.Visibility=Show(!item.Video);
        ShowProperties(item,null);
        Message(item.Video?"Restyle the video, or enlarge a copy. The preview shows the first frame.":
            "Edit or animate this image, or enlarge a copy. Your original stays in place.");
        PreviewHint.Text="Loading preview…";
        if(Viewer.Opened){
            Viewer.Position(CurrentIndex,matches.Count);
            Viewer.GalleryPicture(item.Title,null,true);
            await (BrowseWork=LoadSelectedPreview());
        }else if(!OfflineTest)await LoadSelectedPreview();
    }

    internal async Task LoadSelectedPreview(){
        if(Selected is not { } item)return;
        Cancel(ref preview);
        preview=new();
        var ct=preview.Token;
        InspectFile.Visibility=Visibility.Collapsed;
        try{
            library.Validate(item);
            Picture.Source=(Gallery.SelectedItem as Tile)?.Thumbnail;
            selectedPreview=lastImage!=null && lastKey==ImageKey(item)
                ?Task.FromResult<LibraryPreview.Decoded?>(lastImage)
                :LibraryPreview.WithDetails(item.FullPath,1280,ct);
            var image=await selectedPreview;
            if(ct.IsCancellationRequested)return;
            library.Validate(item);
            lastImage=image;lastKey=ImageKey(item);
            Picture.Source=image?.Image;
            Picture.Visibility=Show(image!=null);
            InspectFile.Visibility=Show(image!=null);
            Viewer.GalleryPicture(item.Title,image?.Image);
            ShowProperties(item,image);
            PreviewHint.Text=image==null?"Preview unavailable":"";
        }catch(OperationCanceledException){}
        catch(Exception ex){
            if(!ct.IsCancellationRequested){
                Picture.Source=null;
                Picture.Visibility=Visibility.Collapsed;
                Viewer.GalleryPicture(item.Title,null);
                PreviewHint.Text="Preview unavailable";Failure(ex);
            }
        }
    }
    void ShowProperties(LibraryFile item,LibraryPreview.Decoded? preview)
    {
        FormatName.Text=Path.GetExtension(item.Name)[1..].ToUpperInvariant();
        string date=item.ModifiedUtc.ToLocalTime().ToString("MMM d, yyyy  ·  h:mm tt");
        LocationText.Text=$"{date}    ·    Trinity {item.Version}";
        LocationText.ToolTip=item.FullPath;
        ActualName.Text=item.Name;
        ActualName.ToolTip=item.FullPath;
        ActualName.Visibility=Show(item.Label.Length>0);
        AudioDetails.Visibility=Show(preview?.Movie!=null);
        string description=Bytes(item.Size);
        if(preview!=null)description=$"{preview.Width} × {preview.Height}   ·   {description}";
        if(preview?.Movie is { } video)
        {
            AudioDetails.Text=video.Audio.Length==0?"No audio":video.Audio.ToUpperInvariant()+" audio";
            if(video.Seconds is >0 and <864000)
            {
                var time=TimeSpan.FromSeconds(video.Seconds);
                string duration=time.TotalSeconds<1?$"{time.TotalMilliseconds:0} ms":
                    time.TotalHours>=1?$"{(int)time.TotalHours}:{time.Minutes:00}:{time.Seconds:00}":
                    $"{time.Minutes}:{time.Seconds:00}";
                description+="   ·   "+duration;
            }
        }
        PropertiesText.ToolTip=PropertiesText.Text=description;
    }
    static string Bytes(long size)=>size switch {
        >=1073741824=>$"{size/1073741824d:N1} GiB",
        >=1048576=>$"{size/1048576d:N1} MiB",
        >=1024=>$"{size/1024d:N0} KiB",
        _=>$"{size} B"
    };

    async void Send(object sender,RoutedEventArgs e){
        if(SavingNote || Filtering || Selected is not { } item || Owner is not MainWindow studio || !Actions.IsEnabled)return;
        Actions.IsEnabled=false;
        try{
            int mode=int.Parse((string)((Button)sender).Tag);
            var requested=selectedPreview;
            if(requested is {IsCompleted:false})Message("Preparing the source preview…");
            var decoded=requested==null?null:await requested;
            if(SavingNote || Filtering || !IsVisible || item!=Selected || requested!=selectedPreview || scanning || copy!=null)return;
            if(HasDraft){AskAboutLabel(Decision.Send,(Button)sender);return;}
            if(studio.UseLibraryFile(library,item,mode,decoded?.Image,this,
                decoded==null?null:(decoded.Width,decoded.Height))){
                EndLabel();
                DialogResult=true;
            }
        }catch(OperationCanceledException){
            // The user changed selection or closed Files.
        }catch(Exception ex){Failure(ex);}
        finally{Actions.IsEnabled=true;}
    }
    async void Enlarge(object? sender,RoutedEventArgs? e){
        if(SavingNote || Filtering || Selected is not { } item)return;
        try{
            library.Validate(item);
            var dialog=new UpscaleWindow(client,file:item.FullPath,expected:MediaStamp.From(item)){Owner=this};
            dialog.ShowDialog();
            if(dialog.LibraryCopy is string path){
                await Reload(path,true);
                if(Selected?.FullPath==path)Message("Enlarged copy selected. Your original is still in Files.");
            }
        }catch(Exception ex){Failure(ex);}
    }
    void PlayVideo(object sender,RoutedEventArgs e){
        if(Selected is not {Video:true} item)return;
        try{
            library.Validate(item);
            Process.Start(new ProcessStartInfo(item.FullPath){UseShellExecute=true})?.Dispose();
        }catch(Exception){Message("Could not open the MP4. Refresh Files or check your default video player.",true);}
    }
    void Reveal(object sender,RoutedEventArgs e){
        if(SavingNote || Filtering || Selected is not { } item)return;
        try{
            library.Validate(item);
            var explorer=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.Windows),"explorer.exe");
            Process.Start(new ProcessStartInfo(explorer,"/select,\""+item.FullPath+"\""){UseShellExecute=false})?.Dispose();
        }catch(Exception ex){Failure(ex);}
    }
    bool closeAfterCopy;
    internal Action<long,long>? CopyCheckpoint { get; set; }
    internal async Task<string> CopyLocal(string source,string? destination,LibraryFile? selected=null){
        if(SavingNote || Filtering || copy!=null || scanning)throw new TrinityException("Wait for Files to finish first.");
        using var owner=new CancellationTokenSource();
        copy=owner;
        closeAfterCopy=false;
        Interactive(false);
        SaveIndicator.Visibility=CopyPercent.Visibility=Visibility.Visible;
        CopyPercent.Text="0%";
        SaveActivity.Value=0;
        DoneButton.Content="Cancel copy";DoneButton.ToolTip="Cancel this copy   ·   Esc";
        Message("Checking the file…");
        bool canClose=false;
        var progress=new Progress<(long Bytes,long Total)>(p=>{
            if(copy!=owner || owner.IsCancellationRequested)return;
            double percent=100d*p.Bytes/p.Total;
            SaveActivity.Value=percent;
            CopyPercent.Text=$"{Math.Floor(percent)}%";
            Message(p.Bytes==p.Total?"Finishing your copy…":$"Copying   {p.Bytes/1048576d:N1} of {p.Total/1048576d:N1} MiB   ·   Esc to cancel");
        });
        try{
            var path=await MediaCopy.Save(source,destination,owner.Token,library,selected,progress,CopyCheckpoint);
            canClose=true;
            return path;
        }catch(OperationCanceledException){
            canClose=true;
            throw;
        }finally{
            copy=null;
            SaveIndicator.Visibility=CopyPercent.Visibility=Visibility.Collapsed;
            SaveActivity.Value=0;
            Interactive(true);
            DoneButton.Content="Done";DoneButton.ToolTip="Return to the studio   ·   Esc";
            if(closeAfterCopy && canClose)Close();
        }
    }
    void CancelCopy(){
        copy?.Cancel();
        Message("Cancelling the copy…");
    }
    async void AddCopy(object sender,RoutedEventArgs e){
        if(SavingNote || Filtering || copy!=null || scanning)return;
        var open=new OpenFileDialog{Title="Copy a file into Trinity’s output folder",AddToRecent=false,DereferenceLinks=false,
            Filter="Pictures and videos|*.png;*.jpg;*.jpeg;*.mp4",CheckFileExists=true};
        try{
            if(open.ShowDialog(this)!=true)return;
            if(files.Any(f=>string.Equals(open.FileName,f.FullPath,StringComparison.OrdinalIgnoreCase))){
                await Reload(open.FileName,true);
                if(string.Equals(Selected?.FullPath,open.FileName,StringComparison.OrdinalIgnoreCase))
                    Message("This file is already in Files. Selected the existing copy.");
                return;
            }
            string path=await CopyLocal(open.FileName,null);
            if(closeAfterCopy)return;
            await Reload(path,true);
            if(Selected?.FullPath==path)Message("Added a copy. Your original is still in its folder.");
        }catch(OperationCanceledException){if(!closeAfterCopy)Message("Copy cancelled.");}
        catch(Exception ex){Failure(ex);}
    }
    async void SaveCopy(object? sender,RoutedEventArgs? e){
        if(SavingNote || Filtering || Selected is not { } item || copy!=null || scanning)return;
        string ext=Path.GetExtension(item.Name);
        var save=new SaveFileDialog{Title="Save a new copy – Trinity",AddToRecent=false,DefaultExt=ext,
            FileName=Path.GetFileNameWithoutExtension(item.Name)+"-copy"+ext,AddExtension=true,
            Filter="Same format (*"+ext+")|*"+ext,OverwritePrompt=false};
        try{
            if(save.ShowDialog(this)!=true)return;
            if(!string.Equals(Path.GetExtension(save.FileName),ext,StringComparison.OrdinalIgnoreCase))
                throw new TrinityException("Choose an unused name ending in "+ext+".");
            await CopyLocal(item.FullPath,save.FileName,item);
            if(closeAfterCopy)return;
            if(files.Any(f=>string.Equals(Path.GetDirectoryName(f.FullPath),Path.GetDirectoryName(save.FileName),StringComparison.OrdinalIgnoreCase)))
                await Reload(save.FileName,true);
            Message("Saved a separate copy as "+Path.GetFileName(save.FileName)+".");
        }catch(OperationCanceledException){if(!closeAfterCopy)Message("Copy cancelled.");}
        catch(Exception ex){Failure(ex);}
    }
    internal static string DisplayPath(string path){
        foreach(string key in new[]{"TEMP","LOCALAPPDATA","USERPROFILE"}){
            var folder=Environment.GetEnvironmentVariable(key)?.TrimEnd('\\');
            if(!string.IsNullOrEmpty(folder) && path.StartsWith(folder+"\\",StringComparison.OrdinalIgnoreCase))
                return "%"+key+"%"+path[folder.Length..];
        }
        return path;
    }
    void ShowLocations(object sender,RoutedEventArgs e){
        if(!Locations.IsEnabled || Deciding)return;
        var root=Directory.GetParent(library.OutputFolder)!.Parent!.FullName;
        OutputLocation.Text=DisplayPath(library.OutputFolder);
        ModelLocation.Text=DisplayPath(Path.Combine(root,"java-tools","trinity-ai","models"));
        LocationOverlay.Visibility=Visibility.Visible;
        DismissLocations.Focus();
    }
    void HideLocations(object? sender,RoutedEventArgs? e){
        LocationOverlay.Visibility=Visibility.Collapsed;
        OutputLocation.Clear();ModelLocation.Clear();Locations.Focus();
    }
    void LocationOutside(object sender,MouseButtonEventArgs e){
        if(e.OriginalSource==LocationOverlay){e.Handled=true;HideLocations(null,null);}
    }
    void Keys(object sender,KeyEventArgs e){
        if(Viewer.Opened){
            if(e.Key==Key.I && Keyboard.Modifiers==ModifierKeys.Control){
                if(!e.IsRepeat)Viewer.Close();
                e.Handled=true;
            }else e.Handled=Viewer.HandleKey(e.Key);
            return;
        }
        if(LocationOverlay.Visibility==Visibility.Visible){
            if(e.Key==Key.Escape){HideLocations(null,null);e.Handled=true;}
            return;
        }
        if(e.IsRepeat && e.Key==Key.Enter){e.Handled=true;return;}
        if(SavingNote){
            if(e.SystemKey==Key.F4)return;
            if(e.Key==Key.Escape && !e.IsRepeat)DeferClose(!closeAfterNote);
            if(e.Key!=Key.Tab && !(DoneButton.IsKeyboardFocused && e.Key is Key.Enter or Key.Space))
                e.Handled=true;
            return;
        }
        if(Deciding){
            if(e.Key==Key.Escape){ResumeLabel(null,null);e.Handled=true;}
            else if(e.Key is Key.F2 or Key.F5 || Keyboard.Modifiers.HasFlag(ModifierKeys.Control))e.Handled=true;
            return;
        }
        if(copy!=null){
            if(e.Key==Key.Escape){CancelCopy();e.Handled=true;}
            return;
        }
        if(scanning)return;
        if(e.Key==Key.Escape){
            if(Kind.IsDropDownOpen || Sort.IsDropDownOpen || Release.IsDropDownOpen)return;
            if(HasDraft)AskAboutLabel(Decision.Cancel);
            else if(Editing)CancelLabel(null,null);
            else Close();
        }else if(Filtering && e.Key!=Key.F5 && !(e.Key==Key.F && Keyboard.Modifiers==ModifierKeys.Control))return;
        else if(e.Key==Key.Enter && LabelText.IsKeyboardFocused)SaveLabel(null,null);
        else if(e.Key==Key.F5)RefreshFiles(null,null);
        else if(e.Key==Key.F2)EditLabel(null,null);
        else if(Keyboard.Modifiers==ModifierKeys.Control && e.Key==Key.F){Query.Focus();Query.SelectAll();}
        else if(e.Key==Key.Down && Query.IsKeyboardFocused && Gallery.SelectedItem!=null){
            Gallery.ScrollIntoView(Gallery.SelectedItem);
            if(Gallery.ItemContainerGenerator.ContainerFromItem(Gallery.SelectedItem) is ListBoxItem tile)tile.Focus();
            else Gallery.Focus();
        }
        else if(e.Key==Key.Space && Keyboard.Modifiers==ModifierKeys.None && Gallery.IsKeyboardFocusWithin){
            if(!e.IsRepeat)ToggleStar(null,null);
        }
        else if(Keyboard.Modifiers==ModifierKeys.Control && e.Key==Key.I){if(!e.IsRepeat)InspectPicture(null,null);}
        else if(Keyboard.Modifiers==ModifierKeys.Control && e.Key==Key.U)Enlarge(null,null);
        else if(Keyboard.Modifiers==ModifierKeys.Control && e.Key==Key.S)SaveCopy(null,null);
        else if(e.Key==Key.Enter && Gallery.IsKeyboardFocusWithin && Selected is { } item)
            Send(item.Video?Restyle:target==2?Animate:Edit,new RoutedEventArgs());
        else return;
        e.Handled=true;
    }
    void Done(object sender,RoutedEventArgs e){
        if(SavingNote){DeferClose(!closeAfterNote);return;}
        if(copy!=null)CancelCopy();else Close();
    }
    internal void ClosingFiles(object? sender,CancelEventArgs e){
        Viewer.Close();
        if(LocationOverlay.Visibility==Visibility.Visible)HideLocations(null,null);
        if(SavingNote){e.Cancel=true;DeferClose(true);return;}
        if(copy!=null){e.Cancel=true;closeAfterCopy=true;CancelCopy();return;}
        if(HasDraft){e.Cancel=true;AskAboutLabel(Decision.Close);}
    }
    void ClosedFiles(object? sender,EventArgs e){
        Gallery.LayoutUpdated-=RevealTile;
        filtering?.Cancel();filtering=null;
        SearchMotion.IsIndeterminate=false;
        lifetime.Cancel();lifetime.Dispose();
        Cancel(ref thumbs);Cancel(ref preview);
    }
}
