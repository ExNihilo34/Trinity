using System;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Text.RegularExpressions;

namespace TrinityNative.Core;

public sealed record Workflow(string Mode, bool Ready, string Detail, bool AiRestyle, bool Blocked);
public sealed record EngineInfo(bool Online, string Detail, string Route, string Model, string[] Checkpoints, Workflow[] Workflows)
{
    // Trinity 2.81 reports video grading separately from neural restyling.
    // A ComfyUI still can be ready only after the user picks a checkpoint.
    internal bool CanRender(string renderer,string mode,string checkpoint="")
    {
        var flow=Workflows.FirstOrDefault(item=>item.Mode==mode);
        if(flow==null || flow.Blocked)return false;
        if(renderer=="java")return flow.Ready;
        if(!Online || mode=="video-to-video" && !flow.AiRestyle)return false;
        if(renderer=="comfy" && mode.EndsWith("-to-image",StringComparison.Ordinal)){
            if(checkpoint.Length>0)return Checkpoints.Contains(checkpoint,StringComparer.Ordinal);
            if(Checkpoints.Length!=0)return false;
        }
        return flow.Ready;
    }

    internal void CheckSelection(string renderer,string mode,string checkpoint,EngineInfo? reviewed)
    {
        if(renderer=="local" && reviewed!=null && (reviewed.Model!=Model || reviewed.Route!=Route))
            throw new TrinityException("The model or sharing setting changed. Review the renderer and try again.");
        if(!CanRender(renderer,mode,checkpoint)){
            if(renderer=="comfy" && Online && mode.EndsWith("-to-image",StringComparison.Ordinal)
                && (checkpoint.Length>0 || Checkpoints.Length>0) && !Checkpoints.Contains(checkpoint))
                throw new TrinityException("Choose an available ComfyUI checkpoint before rendering.");
            if(renderer!="java" && mode=="video-to-video")
                throw new TrinityException("AI restyling is unavailable. Try Java for a full-length grade.");
            var reason=Workflows.FirstOrDefault(item=>item.Mode==mode)?.Detail;
            throw new TrinityException(string.IsNullOrWhiteSpace(reason)?"This renderer is unavailable. Check Models or choose another renderer.":reason);
        }
    }
}
public sealed record Job(string Id, string Mode, string Renderer, string Status, string Detail,
    string Prompt, int Width, int Height, int Seed, bool PrivateSource)
{
    public bool Video => Mode.EndsWith("-to-video",StringComparison.Ordinal);
    public bool Completed => Status == "completed";
    public bool Terminal => Status is "completed" or "failed" or "cancelled";
    // The v2.81 session API deliberately does not return negative prompts.
    public string NegativePrompt => "";
    public string Model {get;init;}="";
    public string Route {get;init;}="";
}

public sealed class TrinityException(string message) : Exception(message)
{
    internal bool InvalidCheckpoint { get; init; }
}

public sealed record RenderRequest
{
    public string Mode { get; set; } = "text-to-image";
    public string Renderer { get; set; } = "local";
    public string Prompt { get; set; } = "";
    public string NegativePrompt { get; set; } = "";
    public string InputId { get; set; } = "";
    public string Checkpoint { get; set; } = "";
    public string AudioId { get; set; } = "";
    public string Sound { get; set; } = "";
    public int? Width { get; set; }
    public int? Height { get; set; }
    public int? Seed { get; set; }
    public int? Steps { get; set; }
    public int? Frames { get; set; }
    public int? Fps { get; set; }
    public int? Segments { get; set; }
    public double? Cfg { get; set; }
    public double? Strength { get; set; }
    public bool? AiRestyle { get; set; }
    public bool? Stabilize { get; set; }

    internal JsonObject Body()
    {
        if(!Protocol.IsMode(Mode) || Renderer is not ("java" or "local" or "comfy"))
            throw new TrinityException("Choose a supported workflow and engine.");
        if(string.IsNullOrWhiteSpace(Prompt) || Prompt.Length>2000 || (NegativePrompt?.Length??0)>2000
            || Protocol.Sensitive(Prompt) || Protocol.Sensitive(NegativePrompt))
            throw new TrinityException("Use a description of up to 2,000 characters and keep private credentials out of the prompts.");
        bool video=Mode.EndsWith("-to-video",StringComparison.Ordinal), movie=Mode=="video-to-video";
        if((Mode=="text-to-image") != string.IsNullOrEmpty(InputId))
            throw new TrinityException("Choose the source media required by this workflow.");
        JsonObject body=new(){["mode"]=Mode,["renderer"]=Renderer,["prompt"]=Prompt.Trim()};
        if(!string.IsNullOrWhiteSpace(NegativePrompt)) body["negative_prompt"]=NegativePrompt.Trim();
        if(!string.IsNullOrEmpty(InputId)) body["input_id"]=Protocol.Id(InputId);
        if(!video && Renderer=="comfy" && !string.IsNullOrEmpty(Checkpoint)) body["checkpoint"]=Checkpoint;
        if(Seed.HasValue) body["seed"]=Seed.Value;
        if(!movie && Width.HasValue) body["width"]=Width.Value;
        if(!movie && Height.HasValue) body["height"]=Height.Value;
        if(Steps.HasValue) body["steps"]=Steps.Value;
        if(Cfg.HasValue) body["cfg"]=Cfg.Value;
        if(Strength.HasValue && (Mode=="image-to-image" || movie || (Renderer=="local" && video)))
            body["strength"]=Strength.Value;
        if(video)
        {
            if(!movie && Frames.HasValue) body["frames"]=Frames.Value;
            if(!movie && Fps.HasValue) body["fps"]=Fps.Value;
            if(!movie && Segments.HasValue) body["segments"]=Segments.Value;
            if(movie && AiRestyle.HasValue) body["ai_restyle"]=AiRestyle.Value;
            if(Stabilize.HasValue) body["stabilize"]=Stabilize.Value;
            if(!string.IsNullOrEmpty(AudioId)) body["audio_id"]=Protocol.Id(AudioId);
            if(!string.IsNullOrEmpty(Sound)) body["sound"]=Sound;
        }
        return body;
    }
}

internal static class Protocol
{
    public static bool IsMode(string value) => value is "text-to-image" or "image-to-image" or "image-to-video" or "video-to-video";
    public static TrinityException Invalid() => new("Unexpected reply from the local service. Check that Trinity v2.81.0 is running on port 8791.");
    public static bool Sensitive(string? value) => value != null && (value.Contains('\0') ||
        Regex.IsMatch(value,@"(?i)\bbearer\s+\S{8,}|(?:password|api[_ -]?key|token|secret)\s*[:=]",RegexOptions.CultureInvariant|RegexOptions.NonBacktracking));
    public static string Id(string value) => value?.Length==32 && Regex.IsMatch(value,"^[a-f0-9]{32}$") ? value : throw Invalid();
    public static JsonElement Field(this JsonElement node,string key) =>
        node.ValueKind==JsonValueKind.Object && node.TryGetProperty(key,out var result)?result:default;
    public static string Text(this JsonElement node,string key,int max=320) {
        var field=node.Field(key);
        string value=field.ValueKind==JsonValueKind.String?field.GetString()??"":"";
        if(Sensitive(value))return "";
        return value.Length<=max ? value : value[..max];
    }
    public static bool Flag(this JsonElement node,string key) => node.Field(key).ValueKind==JsonValueKind.True;
    public static int Number(this JsonElement node,string key) {
        var value=node.Field(key);
        return value.ValueKind==JsonValueKind.Number && value.TryGetInt32(out int n)?n:0;
    }
    public static Job ReadJob(JsonElement row, string? expected=null) {
        string id=Id(row.Text("id")), status=row.Text("status"), mode=row.Text("mode"), renderer=row.Text("renderer");
        if((expected!=null && expected!=id) || !IsMode(mode) || renderer is not ("java" or "local" or "grade" or "comfy")
            || status is not ("queued" or "checking" or "running" or "completed" or "failed" or "cancelled")) throw Invalid();
        var recipe=row.Field("recipe");
        return new(id,mode,renderer=="grade"?"java":renderer,status,row.Text("detail"),row.Text("prompt",2000),
            recipe.Number("width"),recipe.Number("height"),row.Number("seed"),row.Flag("private_source")){
                Model=recipe.Text("model"),Route=recipe.Text("route")
            };
    }
}
