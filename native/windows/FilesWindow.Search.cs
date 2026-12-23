using System.Runtime.CompilerServices;
using System.Windows;
using TrinityNative.Core;

namespace TrinityNative;

public partial class FilesWindow
{
    // Records are immutable. A renamed or rescanned row gets a fresh cache
    // entry, and a discarded scan cannot be kept alive by the search index.
    readonly ConditionalWeakTable<LibraryFile,string> searchIndex=new();
    CancellationTokenSource? filtering;
    internal bool Filtering=>filtering!=null;
    internal Task FilterWork { get; private set; }=Task.CompletedTask;
    int videos;

    sealed record SearchResult(List<LibraryFile> Rows,int Videos,int Index);
    sealed record QueryState(IReadOnlyList<LibraryFile> Files,LibrarySearch Search,
        int Kind,string? Release,bool Favorites,int Sort,string? Select)
    {
        public SearchResult Run(CancellationToken token)
        {
            int videos=0;
            var results=new List<LibraryFile>();
            foreach(var item in Files){
                token.ThrowIfCancellationRequested();
                if(Kind!=0 && item.Video!=(Kind==2) || Favorites && !item.AnyFavorite ||
                    Release!=null && Release!=item.Version || !Search.Matches(item))continue;
                results.Add(item);
                if(item.Video)videos++;
            }
            var ordered=(Sort switch {
                1=>results.OrderBy(f=>f.ModifiedUtc),
                2=>results.OrderBy(f=>f.Title,StringComparer.CurrentCultureIgnoreCase),
                3=>results.OrderByDescending(f=>f.Size),
                _=>results.OrderByDescending(f=>f.ModifiedUtc)
            }).ToList();
            token.ThrowIfCancellationRequested();
            int index=Select==null?0:ordered.FindIndex(f=>string.Equals(f.FullPath,Select,StringComparison.OrdinalIgnoreCase));
            return new(ordered,videos,Math.Max(0,index));
        }
    }

    void Filter(string? select,bool typing=false)
    {
        filtering?.Cancel();
        Placeholder.Visibility=Show(Query.Text.Length==0);
        ClearSearch.Visibility=Show(Query.Text.Length!=0);
        var request=new QueryState(files,new LibrarySearch(Query.Text,searchIndex),
            Kind.SelectedIndex,Release.SelectedIndex>0?((string)Release.SelectedItem)[1..]:null,
            Favorites.IsChecked==true,Sort.SelectedIndex,select);
        if(files.Count<1000){
            if(Filtering)SetFiltering(null);
            ApplyResult(request.Run(default));
            FilterWork=Task.CompletedTask;
        }else FilterWork=FindMatches(request,typing && Query.Text.Length>0);
    }

    void ApplyResult(SearchResult result)
    {
        matches=result.Rows;
        videos=result.Videos;
        page=result.Index/PageSize;
        ShowPage(result.Index%PageSize);
    }

    void SetFiltering(CancellationTokenSource? owner)
    {
        filtering=owner;
        SearchPulse.Visibility=Show(Filtering);
        SearchMotion.IsIndeterminate=Filtering && SystemParameters.ClientAreaAnimation && !SystemParameters.HighContrast;
        Interactive(!scanning && !SavingNote && copy==null);
    }

    async Task FindMatches(QueryState request,bool typing)
    {
        using var owner=new CancellationTokenSource();
        var token=owner.Token;
        Cancel(ref preview);
        Cancel(ref thumbs);
        SetFiltering(owner);
        Message($"Searching {request.Files.Count:N0} files…");
        try{
            if(typing)await Task.Delay(110,token);
            var result=await Task.Run(()=>request.Run(token),token);
            if(!token.IsCancellationRequested && filtering==owner)ApplyResult(result);
        }catch(OperationCanceledException) when(token.IsCancellationRequested){}
        catch(Exception) when(filtering==owner){
            ApplyResult(new([],0,0));
            Message("Search could not finish. Clear the filters or refresh Files.",true);
        }
        finally{
            if(filtering==owner)SetFiltering(null);
        }
    }
}
