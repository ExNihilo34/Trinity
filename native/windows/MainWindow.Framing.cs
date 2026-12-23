using System.Windows;
using TrinityNative.Core;

namespace TrinityNative;

public partial class MainWindow
{
    (int Width,int Height) RequestedSize()
    {
        if(Pixels.SelectedIndex==sizes.Length-1)
            return (Integer(CustomWidth.Text,"width",64,4096),Integer(CustomHeight.Text,"height",64,4096));
        string[] pair=sizes[Math.Max(0,Pixels.SelectedIndex)].Split('×');
        return (int.Parse(pair[0]),int.Parse(pair[1]));
    }

    void FramingChanged()
    {
        DescribeFraming();
        DiscardProof();
    }

    void DescribeFraming()
    {
        if(FramingHint==null || Fit==null)return;
        string description=Fit.IsChecked==true?"Adds black bars where needed.":"Crops edges only as needed to fill the frame.";
        if(mode==2 && Treatment.SelectedItem is string choice && choice!="Hold")
            description+=" The camera move can still trim the edges.";
        FramingHint.Text=description;
    }

    // Only the source and framing affect this preview. A prompt, selected
    // checkpoint, seed, and inference engine are unnecessary.
    internal async Task PreviewFraming()
    {
        if(!Direct || mode!=1 || busy || closing || checking)return;
        try
        {
            if(Current.File.Length==0)throw new TrinityException("Choose a source picture to preview its framing.");
            CheckNativeSource();
            string source=Current.File;
            var expected=Current.ExpectedSource;
            var (width,height)=RequestedSize();
            NativePlan.ValidateSize(width,height,false);
            bool fit=Fit.IsChecked==true;
            Busy(true,true,"Cancel preview");
            var ct=operation!.Token;
            PhaseText("Previewing framing…","Checking the source at the requested size.");
            var image=await Task.Run(async ()=>
                Decode(await localRenderer.FramingPreview(source,width,height,fit,ct,expected)),ct);
            ct.ThrowIfCancellationRequested();
            CheckNativeSource();
            ClearView();
            SessionJobs("");
            proof=true;
            AspectBadge.Visibility=Visibility.Collapsed;
            Output.Source=image;
            Empty.Visibility=Visibility.Collapsed;
            FramingSize.Text=$"{width} × {height}";
            FramingBadge.Visibility=Visibility.Visible;
            Heading.Text="Framing";
            Summary.Text=(fit?"Fit whole picture":"Crop to fill")+"   ·   Before AI editing";
            Summary.ToolTip=Summary.Text;
            Caption.Text="AI may change the picture. Return to the draft to see the original.";
            Caption.ToolTip=Caption.Text;
            Message("Preview only. Your original is unchanged.");
        }
        catch(OperationCanceledException){Message("Preview cancelled. Your source is unchanged.");}
        catch(Exception ex){Message(Error(ex),true);}
        finally{if(busy)Busy(false);}
    }
}
