using System.Collections.ObjectModel;
using System.Diagnostics;
using System.IO;
using System.Windows.Media;
using Trinity.Engine;

namespace Trinity;

public enum JobState { Waiting, Running, Done, Failed, Cancelled }

/// <summary>One render that the screen can follow.</summary>
public sealed class RenderJob : Observable
{
    JobState state;
    string stage = "Waiting";
    double fraction;
    bool measured;
    ImageSource? preview, picture;
    internal string Id { get; } = Guid.NewGuid().ToString("N");
    internal byte[]? PreviewPng { get; set; }
    internal RenderPlan Plan { get; }
    internal CancellationTokenSource Stop { get; } = new();
    internal RenderResult? Result { get; set; }
    internal double? SecondsLeft { get; set; }
    internal RenderJob(RenderPlan plan) => Plan = plan;

    /// <summary>What a screen reader says for this render.</summary>
    public string Name => Title;
    public string Title => Plan.Still ? Plan.Prompt : Plan.Treatment;
    public string Kind => Plan.Mode switch
    {
        "text-to-image" => "New picture", "image-to-image" => "Picture edit", "image-to-video" => "Camera move", _ => "Video color"
    };
    public JobState State { get => state; internal set { if (Set(ref state, value)) { Raise(nameof(Active)); Raise(nameof(Summary)); } } }
    public string Stage { get => stage; internal set { if (Set(ref stage, value)) Raise(nameof(Summary)); } }
    public double Fraction { get => fraction; internal set => Set(ref fraction, value); }
    public bool Measured { get => measured; internal set => Set(ref measured, value); }
    public ImageSource? Preview { get => preview; internal set { if (Set(ref preview, value)) Raise(nameof(Picture)); } }
    /// <summary>The finished picture, or the one forming now.</summary>
    public ImageSource? Picture { get => picture ?? preview; internal set { if (Set(ref picture, value)) Raise(nameof(Picture)); } }
    public bool Active => State is JobState.Waiting or JobState.Running;
    public string Summary => State switch
    {
        JobState.Running => Stage + (SecondsLeft is > 1 ? $"  ·  about {Text.Duration(SecondsLeft.Value)} left" : ""),
        JobState.Waiting => "Waiting its turn",
        JobState.Done => "Finished in " + Text.Duration(Result?.Took.TotalSeconds ?? 0),
        JobState.Cancelled => "Stopped",
        _ => Stage
    };
}

/// <summary>Runs one render at a time and never blocks the screen.</summary>
internal sealed class RenderQueue(Func<RenderPlan, IProgress<RenderProgress>, CancellationToken, Task<RenderResult>> render)
{
    internal ObservableCollection<RenderJob> Jobs { get; } = [];
    internal event Action<RenderJob>? Finished;
    internal event Action? Changed;
    internal const int Limit = 24;
    internal Task Work { get; private set; } = Task.CompletedTask;
    internal RenderJob? Current => Jobs.FirstOrDefault(j => j.State == JobState.Running);
    internal int Active => Jobs.Count(j => j.Active);

    internal RenderJob Add(RenderPlan plan)
    {
        plan.Validate();
        if (Active >= Limit) throw new TrinityException("The queue is full. Wait for a few renders to finish.");
        var job = new RenderJob(plan);
        Jobs.Add(job);
        Changed?.Invoke();
        if (Work.IsCompleted) Work = Drain();
        return job;
    }

    internal void Cancel(RenderJob job)
    {
        if (!job.Active) return;
        job.Stop.Cancel();
        if (job.State == JobState.Waiting) { job.State = JobState.Cancelled; Changed?.Invoke(); }
        else job.Stage = "Stopping";
    }

    /// <summary>Moves a waiting render to the front of the line.</summary>
    internal void DoNext(RenderJob job)
    {
        if (job.State != JobState.Waiting) return;
        Jobs.Move(Jobs.IndexOf(job), Jobs.IndexOf(Jobs.First(j => j.State == JobState.Waiting)));
        Changed?.Invoke();
    }

    /// <summary>Runs a stopped or failed render again with the same settings.</summary>
    internal RenderJob Retry(RenderJob job)
    {
        var again = Add(job.Plan);
        Jobs.Remove(job);
        Changed?.Invoke();
        return again;
    }

    internal void CancelAll() { foreach (var job in Jobs.Where(j => j.Active).ToArray()) Cancel(job); }

    internal void ClearFinished()
    {
        foreach (var job in Jobs.Where(j => !j.Active).ToArray()) Jobs.Remove(job);
        Changed?.Invoke();
    }

    async Task Drain()
    {
        while (Jobs.FirstOrDefault(j => j.State == JobState.Waiting) is { } job)
        {
            job.State = JobState.Running;
            job.Stage = "Getting ready";
            Changed?.Invoke();
            // Progress is created here, on the screen's thread, so updates arrive there too.
            var progress = new Progress<RenderProgress>(p =>
            {
                if (job.State != JobState.Running || job.Stop.IsCancellationRequested) return;
                job.SecondsLeft = p.SecondsLeft;
                job.Measured = p.Fraction.HasValue;
                if (p.Fraction is { } f) job.Fraction = Math.Max(job.Fraction, f);
                job.Stage = p.Stage;
                if (p.Preview != null && Pictures.Decode(p.Preview) is { } image) (job.Preview, job.PreviewPng) = (image, p.Preview);
            });
            try
            {
                job.Result = await Task.Run(() => render(job.Plan, progress, job.Stop.Token));
                job.Fraction = 1;
                job.State = JobState.Done;
            }
            catch (OperationCanceledException) when (job.Stop.IsCancellationRequested) { job.State = JobState.Cancelled; }
            catch (Exception ex) when (ex is TrinityException or IOException or UnauthorizedAccessException)
            {
                job.Stage = ex is TrinityException ? ex.Message : "Trinity could not read or save a file. Check your free disk space and try again.";
                job.State = JobState.Failed;
            }
            catch (Exception ex)
            {
                Debug.WriteLine(ex);
                job.Stage = "Something unexpected went wrong. Your files are unchanged. Try again.";
                job.State = JobState.Failed;
            }
            job.Preview = null;
            job.PreviewPng = null;
            Changed?.Invoke();
            Finished?.Invoke(job);
        }
    }
}
