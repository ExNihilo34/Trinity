using System.Runtime.CompilerServices;

namespace TrinityNative.Core;

// Capture all values before starting. The running renderer never reads a WPF control.
// One active item at a time keeps GPU usage bounded even on a four-image run.
internal sealed record RenderBatch(NativePlan Plan, int Count, InstalledModel? Model)
{
    internal void Validate()
    {
        Plan.Validate();
        if (Count is < 1 or > 4 || (!Plan.Still && Count != 1) ||
            Plan.Seed > int.MaxValue - (Count - 1))
            throw new TrinityException("Choose one to four images with a lower seed, or one video.");
        if (Plan.Still && (Model == null || Plan.Model != Model.FileName))
            throw new TrinityException("Open Models and select an installed image model first.");
    }

    internal async IAsyncEnumerable<NativeResult> Run(
        NativeRender engine, string folder, IProgress<string> report,
        [EnumeratorCancellation] CancellationToken ct)
    {
        Validate();
        ct.ThrowIfCancellationRequested();
        using var source = Plan.Source == null ? null : NativeRender.LockSource(Plan.Source,Plan.ExpectedSource);
        using var verified = Count > 1 && Model != null
            ? await NativeRender.BatchModel.Open(Model, ct).ConfigureAwait(false)
            : null;
        for (int i = 0; i < Count; i++)
        {
            ct.ThrowIfCancellationRequested();
            var item = Plan with { Seed = Plan.Seed + i };
            yield return await engine.Run(item, folder, report, ct, verified).ConfigureAwait(false);
        }
    }
}
