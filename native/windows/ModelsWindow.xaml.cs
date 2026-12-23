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
    // Keep check results only for the exact file that was read. A model's
    // catalog hash is its expected content, not proof of its current content.
    sealed record CheckResult(ModelLibrary.ModelStamp Stamp, bool Valid);
    readonly Dictionary<string,CheckResult> checks = new(StringComparer.OrdinalIgnoreCase);
    void Remember(InstalledModel model,bool valid=true)
    {
        if (model.Stamp!=null) checks[model.FileName]=new(model.Stamp,valid);
    }
    List<InstalledModel> installed = [];
    List<ModelOffer> matches = [];
    List<ModelOffer> paused = [];
    CancellationTokenSource? active;
    bool downloading, searched;
    CancellationTokenSource? closeFor;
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
    sealed record Row(InstalledModel? Model, ModelOffer? Offer, ModelDownloads.PartialStamp? SavedFile,
                      bool AlreadyInstalled, bool Verified, bool Invalid, bool SelectionUnclear,
                      Brush Outline, Brush Tile, Brush BadgeColor)
    {
        public long Saved => SavedFile?.Length ?? 0;
        public double Completion => Saved>0 && Offer is {Size:>0} ? Math.Clamp(100d*Saved/Offer.Size,0,100) : 0;
        string Title => Model?.Name ?? Offer!.Name;
        public string Name => Title.EndsWith(".safetensors",StringComparison.OrdinalIgnoreCase)
            ? Path.GetFileNameWithoutExtension(Title) : Title;
        public string FileName => Offer!=null && ValidLink(Offer.Source)
            ? Uri.UnescapeDataString(new Uri(Offer.Source).Segments[^1]) : Model?.FileName ?? Offer!.FileName;
        public string Description => AlreadyInstalled ? "Already installed. Discarding the unfinished copy keeps the installed model." :
            Paused && Saved>Offer!.Size ? "The saved copy is larger than expected. Discard it and start again." : Offer?.Description ?? "";
        public bool HasDescription => Description.Length > 0;
        public string Source => Model?.Source ?? Offer?.Source ?? "";
        public string Terms => Model?.Terms ?? Offer?.Terms ?? "";
        public bool HasSource => ValidLink(Source);
        public bool HasTerms => Terms != Source && ValidLink(Terms);
        public bool HasModel => Model != null;
        public bool ShowFileName => !Invalid;
        public bool CanSelect => !Invalid && Model is {Selected:false};
        public bool CanRemove => CanSelect && !SelectionUnclear;
        public bool ShowRemove => HasModel && !Invalid;
        public bool CanDownload => !AlreadyInstalled && Model == null && Offer != null && Saved<=Offer.Size;
        public bool Paused => Saved > 0;
        public string RemovalHint => CanRemove ? "Permanently remove this file from Trinity" :
            SelectionUnclear ? "Choose a model before removing files" : "Choose another model first";
        public string ActionText => Paused ? (Saved==Offer!.Size ? "Finish install" : "Resume") : "Download";
        public string Icon => Invalid ? "\uE7BA" : Model?.Selected == true ? "\uE73E" : HasModel ? "\uE91B" : Paused ? "\uE769" : "\uE896";
        public string Details => Paused ? $"{Bytes(Saved)} of {Bytes(Offer!.Size)} saved" : Bytes(Model?.Size ?? Offer!.Size);
        public string Badge => Invalid ? (Model?.Selected==true ? "Selected   ·   Check failed" : "Check failed") : AlreadyInstalled ? "Extra copy" : Model?.Selected == true ? (Verified ? "Selected   ·   Verified" : "Selected")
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
        await Run("Checking local files…", async (_,_) => {
            await ReadLibrary();
            return installed.Count == 0 ? "Import a file or choose a model from the catalog."
                : "Use a full Stable Diffusion 1.5 checkpoint (.safetensors). GGUF, LoRA and SDXL files are incompatible.";
        }, reload:false, canCancel:false);
    }
    async Task ReadLibrary()
    {
        try
        {
            var (inventory, saved, free) = await Task.Run(() => (library.Inventory(),downloads.Paused(),library.FreeBytes));
            DisplayInventory(inventory.Models,saved,free,inventory.Warning);
        }
        catch(Exception ex) when(ex is TrinityException or IOException or UnauthorizedAccessException)
        {
            // A failed refresh must not leave stale badges or controls active.
            DisplayInventory([],[],-1,Explain(ex));
            throw;
        }
    }
    internal void DisplayInventory(List<InstalledModel> models, List<ModelOffer> saved, long free,string warning="")
    {
        foreach(var key in checks.Keys.ToArray())
        {
            if(!models.Any(m=>m.FileName==key && m.Stamp==checks[key].Stamp))checks.Remove(key);
        }
        if(warning.Length>0 && WarningText.Text!=warning)Scroll.ScrollToTop();
        WarningText.Text=warning;
        LibraryWarning.Visibility=Show(warning.Length>0);
        installed=models;
        paused=saved;
        string count = installed.Count==1 ? "1 model" : $"{installed.Count} models";
        Space.Text = $"{count}   ·   {Bytes(installed.Sum(m=>m.Size))} installed   ·   "+
                     (free>=0 ? $"{Bytes(free)} free" : "Free space unavailable");
        ShowPage(tab,false);
    }
    Row MakeRow(InstalledModel? item, ModelOffer? offer, bool extra=false)
    {
        ModelDownloads.PartialStamp? saved=null;
        if (item==null && offer!=null)
        {
            try { saved=downloads.RecordedPartial(offer); }
            catch(Exception ex) when(ex is TrinityException or IOException or UnauthorizedAccessException)
            { Message(Explain(ex),true); }
        }
        bool chosen = item?.Selected==true;
        var result=item==null?null:checks.GetValueOrDefault(item.FileName);
        bool invalid=result?.Valid==false;
        return new(item,offer,saved,extra,result?.Valid==true,invalid,
            item!=null && WarningText.Text.Length>0 && !installed.Any(m=>m.Selected),
            ColorOf(invalid?"RepairLine":chosen?"Ice":"PanelLine"),
            ColorOf(invalid?"RepairTint":chosen?"Selected":"Surface"),
            ColorOf(invalid || saved!=null?"Warn":"Ice"));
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
            0 => "Choose a model for Native and Local AI. Switch models before removing the selected one.",
            1 => "These SD 1.5 models work with Local AI. Check the source and terms before downloading.",
            _ => "Find public SD 1.5 .safetensors files. Choose a full checkpoint. GGUF, LoRA and SDXL are incompatible."
        };
        var rows = tab switch {
            0 => installed.OrderByDescending(i=>i.Selected).ThenBy(i=>i.Name).Select(i=>MakeRow(i,null)).ToList(),
            1 => ModelDownloads.Catalog.Select(ForOffer).OrderBy(r=>r.HasModel).ToList(),
            _ => matches.Select(ForOffer).ToList()
        };
        ModelList.ItemsSource = rows;
        var resumable = tab==0 ? paused.Select(offer=>MakeRow(null,offer,
            installed.Any(item=>item.Hash.Equals(offer.Hash,StringComparison.OrdinalIgnoreCase)))).Where(r=>r.Paused).ToList() : [];
        PausedList.ItemsSource = resumable;
        ResumeSection.Visibility = Show(resumable.Count>0);
        Empty.Visibility = Show(rows.Count==0 && resumable.Count==0);
        if(tab==0 && rows.Count==0 && resumable.Count!=0)
            Hint.Text="Resume a saved download below, import a model or choose one from the catalog.";
        bool unavailable=tab==0 && LibraryWarning.Visibility==Visibility.Visible;
        EmptyButton.Visibility = Show(tab!=1 && !unavailable);
        EmptyTitle.Text = unavailable ? "No readable models" : tab==0 ? "Add your first image model" : searched ? "No matching checkpoints" : "Choose a model from Hugging Face";
        EmptySymbol.Text = tab==0 ? "\uE896" : "\uE721";
        EmptyHint.Text = unavailable ? "Check the message above, then refresh your library." : tab==0 ? "Import a full SD 1.5 .safetensors file or download a model from the catalog."
            : "Try Lykon/DreamShaper or paste a public model link.";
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
    internal async Task Run(string label, Func<IProgress<ModelProgress>,CancellationToken,Task<string>> action,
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
        if (reviewFor==op) FinishReview(false);
        active=null;
        downloading=false;
        Progress.IsIndeterminate=false;
        Progress.Visibility=CancelButton.Visibility=Visibility.Collapsed;
        DoneButton.Visibility=Visibility.Visible;
        Header.IsEnabled=Body.IsEnabled=true;
        Message(result,failed);
        bool shouldClose=closeFor==op && !failed;
        closeFor=null;
        if(shouldClose)Close();
    }
    void Cancel(object sender, RoutedEventArgs e)
    {
        if(active==null || !CancelButton.IsEnabled) return;
        CancelButton.IsEnabled=false;
        Message(downloading?"Pausing download…":"Canceling…");
        active.Cancel();
    }
    void Done(object sender,RoutedEventArgs e) => Close();
    void Keys(object sender,KeyEventArgs e)
    {
        if(review!=null) {
            if(e.Key==Key.Escape){e.Handled=true;FinishReview(false);}
            else if(e.Key==Key.F5)e.Handled=true;
            return;
        }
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
    internal static void PrepareFolder(string path)
    {
        if(Directory.Exists(path))return;
        if(!Directory.Exists(Path.GetDirectoryName(path)))
            throw new TrinityException("Set up the local image tools first. See START HERE before creating a models folder.");
        Directory.CreateDirectory(path);
    }
    void OpenFolder(object sender,RoutedEventArgs e)
    {
        try{
            PrepareFolder(library.Folder);
            Process.Start(new ProcessStartInfo(library.Folder){UseShellExecute=true})?.Dispose();
        }catch(Exception ex){Message(Explain(ex),true);}
    }
    void OpenLink(object sender,RoutedEventArgs e)
    {
        if(((Button)sender).Tag is not string url || !ValidLink(url))return;
        try{Process.Start(new ProcessStartInfo(url){UseShellExecute=true})?.Dispose();}
        catch(Exception){Message("Could not open the link in your browser.",true);}
    }
    async Task<bool> ConfirmSpace(string title,string name,long required,string details,string accept)
    {
        long available=library.FreeBytes;
        const long reserve=256L << 20;
        if(available>=0 && required>0 && required>available-reserve){
            Message($"This needs {Bytes(required)} plus 256 MiB of free space. Free up space on the model drive and try again.",true);
            return false;
        }
        string space=available>=0 ? $"{Bytes(available)} free on the model drive." : "Free space is unavailable.";
        return await Confirm(title,$"{name}\n\n{details}\n{space}\n\n{library.Folder}",accept);
    }
    async void Import(object sender,RoutedEventArgs e)
    {
        if(active!=null)return;
        try{
            var picker=new OpenFileDialog{Title="Import an SD 1.5 checkpoint",Filter="Safetensors checkpoint|*.safetensors",
                Multiselect=false,CheckFileExists=true,AddToRecent=false};
            if(picker.ShowDialog(this)!=true)return;
            var file=new FileInfo(picker.FileName);
            if(!await ConfirmSpace("Import model?",file.Name,file.Length,
                $"Copy {Bytes(file.Length)} into Trinity and check compatibility. The original file stays in place.","Import copy"))return;
            await Run("Checking the model…",async (progress,ct)=>{
                var model=await Task.Run(()=>library.ImportAsync(file.FullName,progress,ct),ct);
                Remember(model);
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
            var stamp=downloads.RecordedPartial(offer);
            if(stamp!=row.SavedFile){
                Message("The saved download changed. Refresh Models to check the new size.",true);
                return;
            }
            long saved=stamp?.Length??0;
            if(saved>offer.Size){Message("The saved download is too large. Discard it and try again.",true);return;}
            bool complete=saved==offer.Size;
            string amount=complete?$"Verify and install the saved {Bytes(saved)} file."
                : saved>0?$"{Bytes(saved)} saved. Download {Bytes(offer.Size-saved)} more.\nAllow {Bytes(offer.Size)} for a fresh working copy."
                : $"Download {Bytes(offer.Size)} from Hugging Face.";
            if(!await ConfirmSpace(complete?"Finish install?":saved>0?"Resume download?":"Download model?",row.FileName,complete?0:offer.Size,
                $"{amount}\nReview the model’s terms before using it.",row.ActionText))return;
            if(downloads.RecordedPartial(offer)!=stamp){
                Message("The saved download changed while you were deciding. Refresh Models and check the new size.",true);
                return;
            }
            await Run($"Downloading {offer.Name}…",async (progress,ct)=>{
                var model=await Task.Run(()=>downloads.DownloadAsync(offer,progress,ct,stamp),ct);
                Remember(model);
                tab=0; Scroll.ScrollToTop();
                return model.Selected ? $"Installed and selected {model.Name} for Local AI." : $"Installed {model.Name}. Choose Use to select it for Local AI.";
            },transfer:true);
        }catch(Exception ex){Message(Explain(ex),true);}
    }
    async void Discard(object sender,RoutedEventArgs e)
    {
        var row=Data(sender);
        if(active!=null || !row.Paused || row.Offer is not ModelOffer offer || row.SavedFile is not { } expected)return;
        string consequence=row.AlreadyInstalled?"The installed model will stay in your library.":"A new download will start from the beginning.";
        if(!await Confirm("Discard partial download?",$"{row.FileName}\n\nRemove {Bytes(expected.Length)} of saved progress? {consequence}",
            "Discard copy",true))return;
        await Run("Discarding partial download…",async (_,_)=>{
            await Task.Run(()=>downloads.Discard(offer,expected));
            return "Partial download removed.";
        }, canCancel:false);
    }
    async void Verify(object sender,RoutedEventArgs e) => await CheckModel(Data(sender),select:false);
    async void Select(object sender,RoutedEventArgs e) => await CheckModel(Data(sender),select:true);
    async Task CheckModel(Row row,bool select)
    {
        if(active!=null || row.Model is not { } model || (select && !row.CanSelect))return;
        await Run($"Checking {model.Name}…",async (progress,ct)=>{
            try
            {
                await Task.Run(()=>select ? library.SelectAsync(model,progress,ct)
                                          : library.VerifyAsync(model,progress,ct),ct);
            }
            catch(TrinityException ex) when(ex.InvalidCheckpoint)
            {
                Remember(model,false);
                throw new TrinityException("Check failed. The model was left in place. See the repair steps on its card.");
            }
            Remember(model);
            if(!select)return $"Verified {model.Name}. Its SHA-256 checksum matches.";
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
        if(active!=null || !Data(sender).CanRemove || Data(sender).Model is not {Selected:false} model ||
            !await Confirm("Remove model permanently?",$"{model.Name}\n{model.FileName}   ·   {Bytes(model.Size)}\n\nPermanently delete this file from Trinity’s models folder? Saved setups that use it will need the model again.","Delete model",true))return;
        await Run($"Checking the queue and verifying {model.Name} before removal…",async (_,ct)=>{
            await CheckJobs(ct);
            await Task.Run(()=>library.Remove(model),ct);
            checks.Remove(model.FileName);
            return $"Removed {model.Name} from the Trinity models folder.";
        },canCancel:false);
    }
}
