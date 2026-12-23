using System.ComponentModel;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.NetworkInformation;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

public partial class ModelsWindow : Window
{
    readonly TrinityClient client;
    readonly ModelLibrary library;
    readonly ModelDownloads downloads;
    readonly HashSet<string> verified = new(StringComparer.OrdinalIgnoreCase);
    List<InstalledModel> installed = [];
    List<ModelOffer> matches = [];
    List<ModelOffer> paused = [];
    CancellationTokenSource? active;
    bool downloading, closeWhenIdle, searched;
    int tab;
    public bool UseLocal { get; private set; }

    public ModelsWindow(TrinityClient client) : this(client, new ModelLibrary()) {}
    internal ModelsWindow(TrinityClient client, ModelLibrary library)
    {
        this.client = client;
        this.library = library;
        downloads = new ModelDownloads(library);
        InitializeComponent();
        App.PlaceCheckWindow(this);
        Width = Math.Min(Width, SystemParameters.WorkArea.Width * .94);
        Height = Math.Min(Height, SystemParameters.WorkArea.Height * .92);
        FolderButton.ToolTip = library.Folder;
        FindButton.IsEnabled = false;
    }

    // The data template retains the exact offer or installation the user reviewed.
    // An index into a refreshed list could refer to a different file.
    sealed record Row(InstalledModel? Model, ModelOffer? Offer, long Saved, bool Verified,
                      Brush Outline, Brush Tile, Brush BadgeColor)
    {
        string Title => Model?.Name ?? Offer!.Name;
        public string Name => Title.EndsWith(".safetensors",StringComparison.OrdinalIgnoreCase)
            ? Path.GetFileNameWithoutExtension(Title) : Title;
        public string FileName => Offer!=null && ValidLink(Offer.Source)
            ? Uri.UnescapeDataString(new Uri(Offer.Source).Segments[^1]) : Model?.FileName ?? Offer!.FileName;
        public string Description => Offer?.Description ?? "";
        public bool HasDescription => Description.Length > 0;
        public string Source => Model?.Source ?? Offer?.Source ?? "";
        public string Terms => Model?.Terms ?? Offer?.Terms ?? "";
        public bool HasSource => ValidLink(Source);
        public bool HasTerms => Terms != Source && ValidLink(Terms);
        public bool HasModel => Model != null;
        public bool CanRemove => Model is {Selected:false};
        public bool CanDownload => Model == null && Offer != null;
        public bool Paused => CanDownload && Saved > 0;
        public string RemovalHint => CanRemove ? "Permanently remove this file from Trinity" : "Choose another model first";
        public string ActionText => Paused ? (Saved==Offer!.Size ? "Finish install" : "Resume") : "Download";
        public string Icon => Model?.Selected == true ? "\uE73E" : HasModel ? "\uE91B" : Paused ? "\uE769" : "\uE896";
        public string Details => Paused ? $"{Bytes(Saved)} of {Bytes(Offer!.Size)} saved" : Bytes(Model?.Size ?? Offer!.Size);
        public string Badge => Model?.Selected == true ? (Verified ? "Selected   ·   Verified" : "Selected")
            : Verified ? "Verified" : HasModel && Offer != null ? "Installed" : Paused ? "Paused" : "";
        public bool HasBadge => Badge.Length > 0;
    }

    static string Bytes(long n) => n switch {
        <0 => "Unknown size",
        <1_000 => $"{n} B",
        <1_000_000 => $"{n / 1e3:0.#} KB",
        <1_000_000_000 => $"{n / 1e6:0.#} MB",
        _ => $"{n / 1e9:0.##} GB"
    };
    Brush ColorOf(string key) => (Brush)FindResource(key);
    static Visibility Show(bool visible) => visible ? Visibility.Visible : Visibility.Collapsed;
    static Row Data(object sender) => (Row)((FrameworkElement)sender).DataContext;
    static bool ValidLink(string url) => Uri.TryCreate(url, UriKind.Absolute, out var uri) &&
        uri.Scheme == Uri.UriSchemeHttps && uri.IsDefaultPort && uri.UserInfo.Length == 0 &&
        uri.Host is "huggingface.co" or "civitai.com";
    bool Confirm(string title, string text) => MessageBox.Show(this,text,title+" – Trinity",
        MessageBoxButton.YesNo,MessageBoxImage.Question,MessageBoxResult.No) == MessageBoxResult.Yes;
    void Message(string text, bool warning=false)
    {
        Status.Text = text;
        Status.ToolTip = text;
        Status.Foreground = ColorOf(warning ? "Warn" : "Soft");
    }
    static string Explain(Exception ex) => ex switch {
        TrinityException error => error.Message,
        UnauthorizedAccessException => "Check that you can read the file and write to the Trinity models folder.",
        IOException => "Check the file, disk space and folder permissions. Close other programs using the model and try again.",
        HttpRequestException => "Hugging Face could not be reached. Check your connection and try again.",
        OperationCanceledException => "The request timed out. Try again.",
        _ => "The operation did not finish. Refresh the library and try again."
    };

    async void OnOpen(object sender, RoutedEventArgs e) => await Scan();
    async void Refresh(object sender, RoutedEventArgs e) => await Scan();
    internal async Task Scan()
    {
        if(active!=null) return;
        verified.Clear();
        await Run("Checking local files…", async (_,_) => {
            await ReadLibrary();
            return installed.Count == 0 ? "Import a file or choose a model from the catalog."
                : "Use a full Stable Diffusion 1.5 checkpoint (.safetensors). GGUF, LoRA and SDXL files are incompatible.";
        }, reload:false, canCancel:false);
    }
    async Task ReadLibrary()
    {
        var (models, saved, free) = await Task.Run(() => (library.Installed(),downloads.Paused(),library.FreeBytes));
        DisplayInventory(models,saved,free);
    }
    internal void DisplayInventory(List<InstalledModel> models, List<ModelOffer> saved, long free)
    {
        installed=models;
        paused=saved;
        string count = installed.Count==1 ? "1 model" : $"{installed.Count} models";
        Space.Text = $"{count}   ·   {Bytes(installed.Sum(m=>m.Size))} installed   ·   "+
                     (free>=0 ? $"{Bytes(free)} free" : "Free space unavailable");
        ShowPage(tab,false);
    }
    Row MakeRow(InstalledModel? item, ModelOffer? offer)
    {
        long saved = item==null && offer!=null ? Math.Max(0,downloads.SavedBytes(offer)) : 0;
        bool chosen = item?.Selected==true;
        return new(item,offer,saved,item!=null && verified.Contains(item.Hash),
            ColorOf(chosen?"Ice":"Line"),ColorOf(chosen?"Selected":"Surface"),ColorOf(saved>0?"Warn":"Ice"));
    }
    Row ForOffer(ModelOffer offer) => MakeRow(installed.FirstOrDefault(m=>
        m.Hash.Equals(offer.Hash,StringComparison.OrdinalIgnoreCase)),offer);
    void ShowPage(int index, bool reset)
    {
        tab = index;
        foreach(var page in new[]{LibraryTab,CatalogTab,HubTab}){
            bool selected = (string)page.Tag == tab.ToString();
            page.Background = ColorOf(selected?"Selected":"Bg");
            page.BorderBrush = ColorOf(selected?"Edge":"Bg");
            page.Foreground = ColorOf(selected?"Ice":"Soft");
        }
        Lookup.Visibility = Show(tab==2);
        Hint.Text = tab switch {
            0 => "Choose a model for Local AI. Switch to another model before removing the selected one.",
            1 => "These SD 1.5 models work with Local AI. Check the source and terms before downloading.",
            _ => "Find public SD 1.5 .safetensors files. Choose a full checkpoint. GGUF, LoRA and SDXL are incompatible."
        };
        var rows = tab switch {
            0 => installed.OrderByDescending(i=>i.Selected).ThenBy(i=>i.Name).Select(i=>MakeRow(i,null)).ToList(),
            1 => ModelDownloads.Catalog.Select(ForOffer).OrderBy(r=>r.HasModel).ToList(),
            _ => matches.Select(ForOffer).ToList()
        };
        ModelList.ItemsSource = rows;
        var resumable = tab==0 ? paused.Select(ForOffer).Where(r=>r.Paused).ToList() : [];
        PausedList.ItemsSource = resumable;
        ResumeSection.Visibility = Show(resumable.Count>0);
        Empty.Visibility = Show(rows.Count==0);
        EmptyButton.Visibility = Show(tab!=1);
        EmptyTitle.Text = tab==0 ? "Add your first image model" : searched ? "No matching checkpoints" : "Choose a model from Hugging Face";
        EmptyHint.Text = tab==0 ? "Import a full SD 1.5 .safetensors file or download a model from the catalog."
            : "Try Lykon/DreamShaper or paste a public model page. Pick the file you want from the results.";
        if(reset) Scroll.ScrollToTop();
    }
    void SwitchTab(object sender, RoutedEventArgs e)
    {
        if(active!=null) return;
        try{
            ShowPage(int.Parse((string)((Button)sender).Tag),true);
            if(tab==2) Query.Focus();
            Message(tab==2 ? "Find models sends only your search or repository name to Hugging Face."
                : "Imports and downloads stay in the Trinity models folder on this PC.");
        }catch(Exception ex){Message(Explain(ex),true);}
    }

    // Allow one operation at a time, including reload of the resulting inventory.
    // Progress callbacks posted before completion must never affect a later task.
    async Task Run(string label, Func<IProgress<ModelProgress>,CancellationToken,Task<string>> action,
                   bool transfer=false, bool reload=true, bool canCancel=true)
    {
        if(active!=null) return;
        using var op=new CancellationTokenSource();
        active=op;
        downloading=transfer;
        Header.IsEnabled=Body.IsEnabled=false;
        DoneButton.Visibility=Visibility.Collapsed;
        CancelButton.Content=transfer?"Pause":"Cancel";
        CancelButton.IsEnabled=true;
        CancelButton.Visibility=Show(canCancel);
        Progress.IsIndeterminate=true;
        Progress.Visibility=Visibility.Visible;
        Message(label);
        string result;
        bool failed=false, finished=false;
        var progress=new System.Progress<ModelProgress>(p=>{
            if(op!=active || finished || op.IsCancellationRequested)return;
            Progress.IsIndeterminate=p.Total<=0;
            if(p.Total>0)Progress.Value=Math.Clamp(100d*p.Done/p.Total,0,100);
            Message(p.Total>0 ? $"{p.Stage}   ·   {Progress.Value:0}%   ·   {Bytes(p.Done)} of {Bytes(p.Total)}" : p.Stage);
        });
        try{
            result=await action(progress,op.Token);
        }catch(OperationCanceledException) when(op.IsCancellationRequested){
            result=transfer?"Download paused. Resume saved data from your library or choose the same file again.":"Canceled.";
        }catch(Exception ex){result=Explain(ex);failed=true;}
        finished=true;
        CancelButton.IsEnabled=false;
        if(reload){
            try{await ReadLibrary();}
            catch(Exception ex){result+=" "+Explain(ex);failed=true;}
        }
        active=null;
        downloading=false;
        Progress.IsIndeterminate=false;
        Progress.Visibility=CancelButton.Visibility=Visibility.Collapsed;
        DoneButton.Visibility=Visibility.Visible;
        Header.IsEnabled=Body.IsEnabled=true;
        Message(result,failed);
        if(closeWhenIdle && !failed)Close();
        closeWhenIdle=false;
    }
    void Cancel(object sender, RoutedEventArgs e)
    {
        if(active==null || !CancelButton.IsEnabled) return;
        CancelButton.IsEnabled=false;
        Message(downloading?"Pausing download…":"Canceling…");
        active.Cancel();
    }
    void Done(object sender,RoutedEventArgs e) => Close();
    void OnClose(object? sender,CancelEventArgs e)
    {
        if(active==null)return;
        e.Cancel=true;
        if(CancelButton.Visibility==Visibility.Visible && CancelButton.IsEnabled &&
           !Confirm(downloading?"Pause download?":"Cancel operation?",downloading?
            "Pause the download and close Models? You can resume the saved data later.":"Cancel the current operation and close Models?"))return;
        closeWhenIdle=true;
        if(CancelButton.Visibility==Visibility.Visible)Cancel(this,new RoutedEventArgs());
    }
    void Keys(object sender,KeyEventArgs e)
    {
        if(e.Key==Key.Escape){e.Handled=true;Close();}
        else if(e.Key==Key.F5){e.Handled=true;Refresh(this,e);}
    }
    void QueryChanged(object sender, TextChangedEventArgs e)
    {
        if(Placeholder==null)return;
        Placeholder.Visibility=Show(string.IsNullOrWhiteSpace(Query.Text));
        FindButton.IsEnabled=!string.IsNullOrWhiteSpace(Query.Text);
        if(!searched || active!=null) return;
        searched=false;
        matches=[];
        ShowPage(2,true);
    }
    void QueryKey(object sender,KeyEventArgs e)
    {
        if(e.Key==Key.Enter){e.Handled=true;Find(sender,e);}
    }
    internal void DisplayMatches(List<ModelOffer> results)
    {
        matches=results;
        searched=true;
        ShowPage(2,true);
    }
    async void Find(object sender,RoutedEventArgs e)
    {
        var query=Query.Text.Trim();
        if(query.Length==0){Query.Focus();Message("Enter a search, repository name or public Hugging Face link first.",true);return;}
        await Run("Looking for public SD 1.5 checkpoints…",async (_,ct)=>{
            DisplayMatches(await downloads.FindAsync(query,ct));
            return matches.Count switch {
                0=>"Try another search or a specific public repository.",
                1=>"One file found. Review the source and terms before downloading.",
                _=>$"{matches.Count} files found. Choose a file to review its size and download."
            };
        },reload:false);
    }
    void OpenFolder(object sender,RoutedEventArgs e)
    {
        try{
            Directory.CreateDirectory(library.Folder);
            Process.Start(new ProcessStartInfo(library.Folder){UseShellExecute=true})?.Dispose();
        }catch(Exception ex){Message(Explain(ex),true);}
    }
    void OpenLink(object sender,RoutedEventArgs e)
    {
        if(((Button)sender).Tag is not string url || !ValidLink(url))return;
        try{Process.Start(new ProcessStartInfo(url){UseShellExecute=true})?.Dispose();}
        catch(Exception){Message("Could not open the link in your browser.",true);}
    }
    bool ConfirmSpace(string title,string name,long required,string details)
    {
        long available=library.FreeBytes;
        const long reserve=256L << 20;
        if(available>=0 && required>0 && required>available-reserve){
            Message($"This needs {Bytes(required)} plus 256 MiB of free space. Free up space on the model drive and try again.",true);
            return false;
        }
        string space=available>=0 ? $"{Bytes(available)} free on the model drive." : "Free space is unavailable.";
        return Confirm(title,$"{name}\n\n{details}\n{space}\n\n{library.Folder}");
    }
    async void Import(object sender,RoutedEventArgs e)
    {
        if(active!=null)return;
        try{
            var picker=new OpenFileDialog{Title="Import an SD 1.5 checkpoint",Filter="Safetensors checkpoint|*.safetensors",
                Multiselect=false,CheckFileExists=true,AddToRecent=false};
            if(picker.ShowDialog(this)!=true)return;
            var file=new FileInfo(picker.FileName);
            if(!ConfirmSpace("Import model?",file.Name,file.Length,
                $"Copy {Bytes(file.Length)} into Trinity and check compatibility. The original file stays in place."))return;
            await Run("Checking the model…",async (progress,ct)=>{
                var model=await Task.Run(()=>library.ImportAsync(file.FullName,progress,ct),ct);
                verified.Add(model.Hash);
                tab=0; Scroll.ScrollToTop();
                return model.Selected ? $"{model.Name} is already selected for native and Local AI renders." : $"{model.Name} is in your library. Choose Use to select it for Local AI.";
            });
        }catch(Exception ex){Message(Explain(ex),true);}
    }
    async void Download(object sender,RoutedEventArgs e)
    {
        var row=Data(sender);
        if(active!=null || !row.CanDownload || row.Offer is not ModelOffer offer)return;
        try{
            long saved=downloads.SavedBytes(offer);
            if(saved>offer.Size){Message("The saved download is too large. Discard it and try again.",true);return;}
            bool complete=saved==offer.Size;
            string amount=complete?$"Verify and install the saved {Bytes(saved)} file."
                : saved>0?$"{Bytes(saved)} saved. Download {Bytes(offer.Size-saved)} more.\nAllow {Bytes(offer.Size)} for a fresh working copy."
                : $"Download {Bytes(offer.Size)} from Hugging Face.";
            if(!ConfirmSpace(complete?"Finish install?":saved>0?"Resume download?":"Download model?",row.FileName,complete?0:offer.Size,
                $"{amount}\nReview the model’s terms before using it."))return;
            await Run($"Downloading {offer.Name}…",async (progress,ct)=>{
                var model=await Task.Run(()=>downloads.DownloadAsync(offer,progress,ct),ct);
                verified.Add(model.Hash);
                tab=0; Scroll.ScrollToTop();
                return model.Selected ? $"Installed and selected {model.Name} for Local AI." : $"Installed {model.Name}. Choose Use to select it for Local AI.";
            },transfer:true);
        }catch(Exception ex){Message(Explain(ex),true);}
    }
    async void Discard(object sender,RoutedEventArgs e)
    {
        var row=Data(sender);
        if(active!=null || !row.Paused || row.Offer is not ModelOffer offer ||
            !Confirm("Discard partial download?",$"Remove {Bytes(row.Saved)} saved for {row.FileName}?\n\nA new download will start from the beginning."))return;
        await Run("Discarding partial download…",async (_,_)=>{
            await Task.Run(()=>downloads.Discard(offer));
            return "Partial download removed.";
        }, canCancel:false);
    }
    async void Verify(object sender,RoutedEventArgs e)
    {
        if(active!=null || Data(sender).Model is not InstalledModel model)return;
        verified.Remove(model.Hash);
        await Run($"Checking {model.Name}…",async (progress,ct)=>{
            await Task.Run(()=>library.VerifyAsync(model,progress,ct),ct);
            verified.Add(model.Hash);
            return $"Verified {model.Name}. Its SHA-256 checksum matches.";
        });
    }
    async void Select(object sender,RoutedEventArgs e)
    {
        if(active!=null || Data(sender).Model is not {Selected:false} model)return;
        verified.Remove(model.Hash);
        await Run($"Checking {model.Name}…",async (progress,ct)=>{
            await Task.Run(()=>library.SelectAsync(model,progress,ct),ct);
            verified.Add(model.Hash);
            UseLocal=true;
            return $"{model.Name} is selected for native and Local AI renders.";
        });
    }
    async Task CheckJobs(CancellationToken ct)
    {
        try{
            var jobs=await client.JobsAsync(ct);
            if(jobs.Any(job=>!job.Terminal))throw new TrinityException("Wait for queued and running jobs to finish before removing a model.");
        }catch(TrinityException ex) when(ex.Message.StartsWith("Trinity is unavailable.",StringComparison.Ordinal)){
            // An offline library may be edited. A listening but unresponsive renderer is unsafe.
            var listeners=IPGlobalProperties.GetIPGlobalProperties().GetActiveTcpListeners();
            if(client.OwnsEngine || listeners.Any(a=>a.Port==8791 && (IPAddress.IsLoopback(a.Address) ||
                a.Address.Equals(IPAddress.Any) || a.Address.Equals(IPAddress.IPv6Any))))
                throw new TrinityException("Trinity could not check the render queue. Refresh the studio and try again.");
        }
    }
    async void Remove(object sender,RoutedEventArgs e)
    {
        if(active!=null || Data(sender).Model is not {Selected:false} model ||
            !Confirm("Remove model permanently?",$"{model.Name}\n{model.FileName}   ·   {Bytes(model.Size)}\n\nPermanently delete this file from Trinity’s models folder? Saved setups that use it will need the model again."))return;
        await Run($"Checking the queue and verifying {model.Name} before removal…",async (_,ct)=>{
            await CheckJobs(ct);
            await Task.Run(()=>library.Remove(model),ct);
            verified.Remove(model.Hash);
            return $"Removed {model.Name} from the Trinity models folder.";
        },canCancel:false);
    }
}
