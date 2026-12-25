using System.Windows;
using System.Windows.Controls;

namespace Trinity.Pages;

/// <summary>Everything that is rendering, waiting or finished since Trinity opened, including work from a phone.</summary>
public partial class QueuePanel : UserControl
{
    readonly MainWindow window;
    RenderQueue Queue => window.Studio.Queue;

    internal QueuePanel(MainWindow window)
    {
        this.window = window;
        InitializeComponent();
        Loaded += (_, _) => { Queue.Changed += Fill; Fill(); };
        Unloaded += (_, _) => Queue.Changed -= Fill;
        Fill();
    }

    internal void Fill()
    {
        // What is happening now comes first, then what is next, then the newest finished work.
        List.ItemsSource = Queue.Jobs.Where(j => j.State == JobState.Running).Concat(Queue.Jobs.Where(j => j.State == JobState.Waiting))
            .Concat(Queue.Jobs.Where(j => !j.Active).Reverse().Take(40)).ToList();
        int active = Queue.Active, ended = Queue.Jobs.Count - active;
        Count.Text = active == 0 ? "Nothing is waiting" : active == 1 ? "1 to go" : $"{active} to go";
        StopAll.IsEnabled = active > 0;
        Tidy.IsEnabled = ended > 0;
    }

    static RenderJob Job(object sender) => (RenderJob)((FrameworkElement)sender).DataContext;
    void CloseClick(object sender, RoutedEventArgs e) => window.CloseOverlay();
    void StopAllClick(object sender, RoutedEventArgs e) => Queue.CancelAll();
    void TidyClick(object sender, RoutedEventArgs e) => Queue.ClearFinished();
    void NextClick(object sender, RoutedEventArgs e) => Queue.DoNext(Job(sender));
    void StopClick(object sender, RoutedEventArgs e) => Queue.Cancel(Job(sender));
    async void RetryClick(object sender, RoutedEventArgs e)
    {
        var job = Job(sender);
        await window.Try(() => { window.Create.Replace(job, Queue.Retry(job)); return Task.CompletedTask; });
    }
    void ShowClick(object sender, RoutedEventArgs e)
    {
        var job = Job(sender);
        window.CloseOverlay();
        window.Go("Create");
        window.Create.ShowJob(job);
    }
}
