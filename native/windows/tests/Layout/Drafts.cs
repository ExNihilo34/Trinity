using System.Windows;
using System.Windows.Controls;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void TestReplacement(TrinityClient client, string? output)
    {
        var w = new MainWindow(client, true);
        var picture = Fixture();
        var result = new Job(new string('a',32), "text-to-image", "local", "completed",
            "Done", "A glass lantern", 512, 512, 128, false);
        var modes = w.Modes.Children.OfType<Button>().ToArray();
        Click(modes[1]);
        w.Negative.Text = "Avoid reflections";
        Click(modes[0]);
        w.SetJobs([result], result.Id);
        w.Present(result, picture);
        // Offscreen confirmation always declines. No blank-looking draft may be lost.
        Click(w.Refine);
        Check(w.PromptBlock.Visibility == Visibility.Visible && w.InputPanel.Visibility == Visibility.Collapsed &&
            w.Save.IsEnabled, "negative-only draft triggers confirmation");
        Click(modes[1]);
        Check(w.Negative.Text == "Avoid reflections", "declining a result leaves a negative prompt intact");
        w.Negative.Clear();
        w.Seed.Text = "0";
        w.Present(result, picture);
        Click(w.Refine);
        Check(w.Seed.Text == "0" && w.Save.IsEnabled, "in-flight seed-only edits are included in confirmation");
        w.Cfg.Text = "6.1";
        w.Strength.Value = 68;
        w.Negative.Text = "Avoid reflections";
        w.Prompt.Text = "Lantern in a garden";
        Pump(() => w.PrepareResult(result,1));
        Check(!w.Save.IsEnabled && w.Output.Source == picture && w.Prompt.Text == result.Prompt &&
            w.Seed.Text == "" && w.SwapDraftButton.Visibility == Visibility.Visible &&
            w.Commands.Visibility == Visibility.Collapsed, "result becomes a reversible draft");
        w.Prompt.Text = "A lantern at midnight";
        Draw(w, 1360, 860, "swap-edit", output);
        Click(w.SwapDraftButton);
        Check(w.Prompt.Text == "Lantern in a garden" && w.Seed.Text == "0" && w.Strength.Value == 68 &&
            w.Negative.Text == "Avoid reflections" && w.Cfg.Text == "6.1" && w.Renderer.SelectedIndex == 3 &&
            w.Output.Source == null, "restore all fields and renderer");
        w.Cfg.Text = "5";
        Click(modes[0]);
        Check(w.SwapDraftButton.Visibility == Visibility.Collapsed, "replacements belong to one workflow");
        Click(modes[1]);
        Click(w.SwapDraftButton);
        Check(w.Prompt.Text == "A lantern at midnight" && w.Output.Source == picture &&
            w.Renderer.SelectedIndex == 0 && !w.Save.IsEnabled, "restore a recent result and its new edits");
        w.Renderer.SelectedIndex = 3;
        Check(w.Cfg.Text == "6.1", "settings are independent between restored drafts");
        Click(w.SwapDraftButton);
        Check(w.Cfg.Text == "5", "prior draft retains its own later edits");

        Click(modes[0]);
        w.Prompt.Text = "A lake in winter";
        w.Seed.Text = "187";
        var recipe = Recipe.From(new NativePlan("text-to-image", "Night at sea", Width:640, Height:512,
            Seed:19, Model:"test.safetensors", Steps:30));
        w.ApplyRecipe(recipe);
        Check(w.Prompt.Text == recipe.Description && w.Seed.Text == "19", "recipe replaces draft");
        Click(w.SwapDraftButton);
        Check(w.Seed.Text == "187" && w.Prompt.Text == "A lake in winter", "recipe replacement is reversible");
        Click(w.SwapDraftButton);
        w.PrepareVariation(recipe);
        Check(w.Seed.Text == "" && w.Steps.Text == "30", "variation uses a new seed");
        Click(w.SwapDraftButton);
        Check(w.Seed.Text == "19" && w.Steps.Text == "30", "variation restores the exact previous recipe");
        Draw(w, 895, 580, "swap-recipe", output);

        var first = new Draft(1) { File="test.png", SourcePreview=picture };
        var edit = new NativeResult(result with{Mode="image-to-image"}, "result.png", new MediaInfo(512,512,false,false),
            new NativePlan("image-to-image", result.Prompt, Source:first.File));
        var entry = new HistoryEntry(edit, new MediaStamp(1,DateTime.UtcNow,"synthetic"), new(picture));
        Check(entry.ComparisonFor(first) == picture, "use exact original object");
        var other = first.Fork();
        other.SourcePreview = Fixture(true);
        Check(entry.ComparisonFor(other) == null, "never substitute a newly selected image at the same path");
        Console.WriteLine("Passed reversible edits, negative-only and zero-seed protection, source identity and recipes.");
    }
}
