using System.IO;
using System.Windows;
using System.Windows.Controls;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static byte[] TinyWave()
    {
        const int samples = 12000;
        using var stream = new MemoryStream();
        using (var writer = new BinaryWriter(stream,System.Text.Encoding.ASCII,true))
        {
            writer.Write("RIFF"u8); writer.Write(36 + samples * 2); writer.Write("WAVEfmt "u8);
            writer.Write(16); writer.Write((short)1); writer.Write((short)1);
            writer.Write(8000); writer.Write(16000); writer.Write((short)2); writer.Write((short)16);
            writer.Write("data"u8); writer.Write(samples * 2);
            for (int n=0; n<samples; n++) writer.Write((short)(1000 * Math.Sin(n*Math.PI*.11)));
        }
        return stream.ToArray();
    }

    static void CheckSound(TrinityClient client,string? output)
    {
        var dir=Directory.CreateTempSubdirectory("Trinity-audio-test-");
        string track=Path.Combine(dir.FullName,"Overture.wav");
        string broken=Path.Combine(dir.FullName,"Broken.wav");
        string image=Path.Combine(dir.FullName,"Picture.png");
        byte[] bytes=TinyWave();
        try
        {
            File.WriteAllBytes(track,bytes);
            File.WriteAllBytes(broken,new byte[116]);
            File.Copy(Path.Combine(AppContext.BaseDirectory,"fixtures/Trinity-PC-v1.0.0-preview.1-create.png"),image);
            var w=new MainWindow(client,true);
            var modes=w.Modes.Children.OfType<Button>().ToArray();
            Pump(()=>w.OpenSource(image,2));
            w.Renderer.SelectedIndex=1;
            w.Prompt.Text="Slow zoom in and a blue sky";
            w.Sound.SelectedIndex=3;
            Check(w.TrackPanel.Visibility==Visibility.Visible && w.ClearTrack.Visibility==Visibility.Collapsed,
                "request a soundtrack before rendering");
            try { w.Request(); throw new Exception("Missing soundtrack accepted."); } catch(TrinityException){}
            Pump(()=>w.ChooseAudio(track));
            Check(w.ChooseTrack.Content.ToString()=="Overture.wav" && w.TrackNote.Text.Contains("on this PC") &&
                w.OutputNote.Text.Contains("Custom audio"),"selected private track");
            w.LocalOnly.IsChecked=false;
            Check(!w.TrackNote.Text.Contains("on this PC"),"soundtrack follows the source restriction");
            w.LocalOnly.IsChecked=true;
            Pump(()=>w.ChooseAudio(broken));
            Check(w.Status.Text.Contains("Kept") && w.ChooseTrack.Content.ToString()=="Overture.wav",
                "bad replacement leaves the selected track intact");
            Click(modes[3]); Click(modes[2]);
            Check(w.Sound.SelectedIndex==3 && w.ChooseTrack.Content.ToString()=="Overture.wav",
                "audio restored with video draft");
            Draw(w,1360,860,"sound",output);
            Draw(w,895,580,"sound",output);
            var root=(FrameworkElement)w.Content;
            w.TrackPanel.BringIntoView();
            root.UpdateLayout();
            var start=w.TrackPanel.TranslatePoint(new Point(),w.Scroll);
            Check(start.Y>=0 && start.Y+w.TrackPanel.ActualHeight<=w.Scroll.ActualHeight+1 &&
                w.Scroll.VerticalOffset>0 && w.TrackNote.Text.Contains("on this PC"),
                "the scrolled laptop view shows the private audio file and removal button together");
            SaveScreen(root,895,580,"sound-selected",output);
            var request=w.Request();
            bytes[^3]^=1;
            File.WriteAllBytes(track,bytes);
            Pump(async ()=>{
                try{
                    await w.PrepareInputs(request,true,default);
                    throw new Exception("A different track was accepted.");
                }catch(TrinityException ex){
                    Check(ex.Message.Contains("soundtrack changed") && request.AudioId=="" && request.InputId=="",
                        "detect a changed track before any submission");
                }
            });
            Click(w.ClearTrack);
            Check(w.TrackPanel.Visibility==Visibility.Collapsed && w.Sound.SelectedIndex==0 &&
                w.Request().Sound=="auto","return to automatic without a stale track");
            w.Sound.SelectedIndex=3;
            Check(w.ClearTrack.Visibility==Visibility.Collapsed,"removed track is forgotten");
            Console.WriteLine("Passed soundtrack selection, privacy, invalid replacement, restoration and removal.");
        }
        finally
        {
            File.Delete(image);
            File.Delete(track);
            File.Delete(broken);
            dir.Delete();
        }
    }
}
