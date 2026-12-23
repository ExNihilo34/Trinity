using System.Globalization;
using System.Windows;
using Microsoft.Win32;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    const string RecipeFilter="Trinity recipe|*.trinity.json";
    void SaveRecipe(object? sender,RoutedEventArgs? e){
        CloseActions();
        if(busy || closing || offscreen || displayed?.Renderer!="native")return;
        try{
            var recipe=Recipe.From(FindNative(displayed).Plan);
            var save=new SaveFileDialog{
                Filter=RecipeFilter,DefaultExt=".trinity.json",AddExtension=true,AddToRecent=false,
                OverwritePrompt=false,FileName="Trinity-"+recipe.Workflow+"-"+displayed.Id[..8]+".trinity.json",
                Title="Save prompt and settings as a recipe – Trinity"
            };
            if(save.ShowDialog(this)!=true)return;
            recipe.Save(save.FileName);
            Message("Recipe saved with settings and any prompt. Source files stay separate.");
        }catch(Exception ex){Message(Error(ex),true);}
    }

    async void OpenRecipe(object? sender,RoutedEventArgs? e){
        if(busy || closing || offscreen)return;
        try{
            var pick=new OpenFileDialog{Title="Open a recipe – Trinity",Filter=RecipeFilter,AddToRecent=false};
            if(pick.ShowDialog(this)!=true)return;
            var item=Recipe.Read(pick.FileName);
            string question=$"Replace the {item.Workflow} draft with this recipe? "+
                "Its source will be cleared. Saved results stay in Files. Review the settings before generating.";
            if(!Confirm("Open recipe?",question))return;
            ApplyRecipe(item);
            var target=Current;
            await CheckEngine(false);
            if(target!=Current || busy || closing)return;
            if(item.Model!="" && nativeModel?.FileName!=item.Model)
                Message("This recipe used a different model. Review Models before generating.",true);
            else Message(mode==0?"Recipe loaded. Review the prompt and settings.":"Recipe loaded. Choose a source to continue.");
        }catch(Exception ex){Message(Error(ex),true);}
    }

    internal void PrepareVariation(Recipe recipe){
        if (recipe.Workflow != "text-to-image") throw new TrinityException("Select a generated picture first.");
        ApplyRecipe(recipe);
        Seed.Clear();
        Current.Seed="";
    }

    internal void ApplyRecipe(Recipe item){
        int index=Array.IndexOf(modes,item.Workflow);
        if(index<0)throw new TrinityException("Unknown recipe workflow.");
        StoreDraft();
        var d=new Draft(index){
            Text=item.Description,Avoid=item.Avoid,Steps=item.Steps.ToString(),Cfg=item.Guidance.ToString(CultureInfo.InvariantCulture),
            Seed=index<2?item.Seed.ToString():"",Strength=item.Strength*100,Size=sizes.Length-1,
            Width=item.Width.ToString(),Height=item.Height.ToString(),Fit=item.Fit,Keep=item.Sound,
            Fps=item.Fps.ToString(),Frames=item.Frames.ToString(),
            Choice=index<2?0:Array.IndexOf(index==2?NativePlan.Moves:NativePlan.Grades,item.Effect)
        };
        drafts.Replace(index,d);
        LoadDraft(index);ClearView();SessionJobs("");
        if(index<2)Prompt.Focus();else Treatment.Focus();
    }
}
