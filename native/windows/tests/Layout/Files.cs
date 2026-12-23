using System.IO;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media.Imaging;
using TrinityNative;
using TrinityNative.Core;

internal static partial class Layout
{
    static void DrawFiles(FilesWindow w,string state,string? output){
        var root=(FrameworkElement)w.Content;
        foreach(var (width,height) in new[]{(840,510),(1220,760),(1760,1040)}){
            root.Measure(new Size(width,height));root.Arrange(new Rect(0,0,width,height));root.UpdateLayout();
            Check(!w.IsLoaded && !w.IsVisible,"Files check remains offscreen");
            foreach(var element in new FrameworkElement[]{w.Query,w.Kind,w.Release,w.Sort,w.Favorites,w.Gallery,w.Refresh,w.Add,w.DoneButton,
                w.Picture,w.Edit,w.Animate,w.Restyle,w.Upscale,w.Export,w.RevealButton,w.Star,w.JavaNote,w.LabelButton,w.LabelText,w.Notice,
                w.CatalogWarning,w.Empty,w.FirstCopy,w.PropertiesText,w.LocationText,w.ActualName,w.AudioDetails,
                w.LabelTarget,w.ApplyLabel,w.DiscardLabel}){
                if(element.Visibility==Visibility.Collapsed ||
                    element==w.LabelText && w.LabelEditor.Visibility==Visibility.Collapsed ||
                    element.IsDescendantOf(w.LabelEditor) && w.LabelEditor.Visibility==Visibility.Collapsed ||
                    w.Details.Visibility==Visibility.Collapsed && element.IsDescendantOf(w.Details))continue;
                var p=element.TranslatePoint(new Point(),root);
                Check(element.ActualWidth>=30 && element.ActualHeight>=10 && p.X>=0 && p.Y>=0 &&
                    p.X+element.ActualWidth<=width && p.Y+element.ActualHeight<=height,
                    $"Files {state} {element.Name} at {width}x{height}, {p} {element.RenderSize}");
            }
            Check(w.Query.ActualWidth>160 && w.Gallery.ActualHeight>200,"usable file search and tiles");
            if(w.LabelDecision.Visibility==Visibility.Visible)
            {
                foreach(var action in new[]{w.KeepSaved,w.DismissDecision,w.ConfirmDecision}){
                    if(action.Visibility!=Visibility.Visible)continue;
                    var at=action.TranslatePoint(new Point(),root);
                    Check(action.IsEnabled && at.Y>0 && at.X>0 && at.Y+action.ActualHeight<=height &&
                        at.X+action.ActualWidth<=width && action.ActualWidth>70,"visible label action "+action.Name);
                }
            }
            if(w.Gallery.SelectedIndex>=0)
            {
                var card=(ListBoxItem)w.Gallery.ItemContainerGenerator.ContainerFromIndex(w.Gallery.SelectedIndex);
                double top=card.TranslatePoint(new Point(),w.Gallery).Y;
                Check(top>=-1 && top+card.ActualHeight<=w.Gallery.ActualHeight+1,
                    $"Files {state} selected tile visible at {width}, y={top} height={card.ActualHeight} of {w.Gallery.ActualHeight}");
            }
            if(w.Gallery.Items.Count>=2){
                var left=(ListBoxItem)w.Gallery.ItemContainerGenerator.ContainerFromIndex(0);
                var right=(ListBoxItem)w.Gallery.ItemContainerGenerator.ContainerFromIndex(1);
                Check(right.TranslatePoint(new Point(),root).X>left.TranslatePoint(new Point(),root).X,
                    "at least two file tiles per row at "+width);
            }
            if(width<1600)SaveScreen(root,width,height,"files-"+state,output);
        }
    }
    static void TestCatalogWarning(FilesWindow window,MediaLibrary library,string metadata,string photo,
        BitmapSource image,string? output)
    {
        byte[] saved=File.ReadAllBytes(metadata);
        File.WriteAllText(metadata,"{");
        window.DisplayScan(library.ScanWithStatus(),photo,true);
        Check(window.CatalogWarning.Visibility==Visibility.Visible && !window.Star.IsEnabled &&
            !window.LabelButton.IsEnabled && window.Edit.IsEnabled && window.Refresh.IsEnabled,
            "catalog problems disable only unsafe changes");
        window.Query.Text="png";
        ClickNote(window,window.Star);
        Click(window.LabelButton);
        Check(window.LabelEditor.Visibility==Visibility.Collapsed && window.CatalogReason.Text.Contains("Native") &&
            File.ReadAllText(metadata)=="{","filtering and shortcuts cannot dismiss or overwrite broken notes");
        foreach(FilesWindow.Tile tile in window.Gallery.Items)tile.Thumbnail=image;
        window.Picture.Source=image;
        window.PreviewHint.Text="";
        DrawFiles(window,"protected",output);
        async Task Retry()
        {
            Click(window.RetryNotes);
            using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(10));
            while(!window.Refresh.IsEnabled) await Task.Delay(10,timeout.Token);
        }
        Pump(Retry);
        Check(window.CatalogReason.Text.Contains("media-library.json") && File.ReadAllText(metadata)=="{",
            "persistent issue shows recovery guidance without rewriting metadata");
        Pump(window.LoadSelectedPreview);
        Check(window.Picture.Source is BitmapSource {IsFrozen:true} && window.PreviewHint.Text=="" &&
            window.PropertiesText.Text.Contains("912 × 576") && window.AudioDetails.Visibility==Visibility.Collapsed,
            "decode the selected PNG from disk while notes remain unavailable");
        foreach(FilesWindow.Tile tile in window.Gallery.Items)tile.Thumbnail=image;
        DrawFiles(window,"recovery",output);
        File.WriteAllBytes(metadata,saved);
        Pump(Retry);
        Check(window.Star.IsEnabled && window.LabelButton.IsEnabled && window.CatalogWarning.Visibility==Visibility.Collapsed &&
            window.Selected is {Favorite:true,Label:"Northern lights"} && window.Query.Text=="png",
            "retry reloads restored notes and preserves filter and selection");
        var scan=library.ScanWithStatus();
        window.DisplayScan(scan with {SkippedJavaCatalogs=1},photo,true);
        Check(window.CatalogWarning.Visibility==Visibility.Visible && window.CatalogReason.Text.Contains("Java") &&
            window.Star.IsEnabled && window.LabelButton.IsEnabled,"Java problems leave Native labels available");
        window.Query.Text="nothing here";
        DrawFiles(window,"java-missing",output);
        Check(window.Reset.IsEnabled && window.CatalogWarning.Visibility==Visibility.Visible,
            "empty search keeps catalog warning");
        Click(window.Reset);
        window.DisplayScan(scan,photo,true);
    }
    static void CheckMovieInfo(TrinityClient client,MediaLibrary library,string clip,string? output)
    {
        var files=new FilesWindow(client,library);
        files.DisplayScan(library.ScanWithStatus(),clip);
        files.Kind.SelectedIndex=2;
        Pump(files.LoadSelectedPreview);
        Check(files.Picture.Source!=null && files.FormatName.Text=="MP4" && files.PropertiesText.Text.Contains("512 × 320")
            && files.PropertiesText.Text.EndsWith("0:03") && files.AudioDetails.Text=="No audio",
            "actual dimensions, duration and absence of audio on rendered movie");
        ((FilesWindow.Tile)files.Gallery.SelectedItem).Thumbnail=(BitmapSource)files.Picture.Source!;
        DrawFiles(files,"clip-info",output);

        string audio=Path.Combine(library.OutputFolder,"Morning.mp4");
        try
        {
            var tools=new MediaTools(MediaTools.Installed);
            Pump(()=>tools.Encode(["-i",clip,"-f","lavfi","-i","sine=frequency=440:duration=3",
                "-c:v","copy","-c:a","aac","-shortest",audio],default));
            files.DisplayScan(library.ScanWithStatus(),audio);
            Pump(files.LoadSelectedPreview);
            Check(files.Picture.Source is BitmapSource && files.AudioDetails.Text=="AAC audio" &&
                files.PropertiesText.Text.Contains("0:03"),"selected clip audio details");
            ((FilesWindow.Tile)files.Gallery.SelectedItem).Thumbnail=(BitmapSource)files.Picture.Source!;
            DrawFiles(files,"audio-info",output);
            files.Gallery.SelectedIndex=files.Gallery.SelectedIndex==0?1:0;
            Check(files.AudioDetails.Visibility==Visibility.Collapsed && !files.PropertiesText.Text.Contains("0:03"),
                "selection never shows details belonging to the last video");
        }
        finally{File.Delete(audio);}
    }

    static void CheckOrientation(string folder,BitmapSource picture)
    {
        var rotated=Path.Combine(folder,"Portrait.jpg");
        try
        {
            var metadata=new BitmapMetadata("jpg");
            metadata.SetQuery("/app1/ifd/{ushort=274}",(ushort)6);
            var encoder=new JpegBitmapEncoder();
            encoder.Frames.Add(BitmapFrame.Create(picture,null,metadata,null));
            using(var file=File.Create(rotated))encoder.Save(file);
            var result=LibraryPreview.WithDetails(rotated,152,default).GetAwaiter().GetResult();
            Check(result is { Width:576, Height:912, Image.PixelWidth:96, Image.PixelHeight:152 },
                "report the rotated image at original display dimensions");
        }
        finally{File.Delete(rotated);}
    }
    static void TestFiles(TrinityClient client,string? output){
        var root=Directory.CreateTempSubdirectory("trinity-files-");
        try{
            var library=new MediaLibrary(root.FullName,Path.Combine(root.FullName,"test.json"));
            var windows=new FilesWindow(client,library);
            var studio=new MainWindow(client,true);
            Check(studio.FilesButton.IsEnabled,"Files entry without engine");
            windows.Display(library.Scan());
            Check(windows.Empty.Visibility==Visibility.Visible,"empty folder state");
            DrawFiles(windows,"empty",output);
            Click(windows.Locations);
            Check(windows.LocationOverlay.Visibility==Visibility.Visible &&
                Environment.ExpandEnvironmentVariables(windows.OutputLocation.Text)==library.OutputFolder &&
                Environment.ExpandEnvironmentVariables(windows.ModelLocation.Text)==Path.Combine(root.FullName,"java-tools","trinity-ai","models") &&
                windows.ModelLocation.IsReadOnly && windows.OutputLocation.IsReadOnly,"read-only paths for this installation");
            DrawFiles(windows,"folders",output);
            Click(windows.DismissLocations);
            Check(windows.LocationOverlay.Visibility==Visibility.Collapsed && windows.OutputLocation.Text=="" &&
                !Directory.EnumerateFileSystemEntries(root.FullName).Any(),"closing locations creates no folders");
            Check(windows.FirstCopy.Visibility==Visibility.Visible && windows.FirstCopy.IsEnabled &&
                windows.Inspector.Visibility==Visibility.Collapsed && Grid.GetColumnSpan(windows.MediaPane)==3,
                "an empty library offers import without a redundant inspector");
            Directory.CreateDirectory(Path.Combine(root.FullName,"Trinity-v2.81.0"));
            string folder=library.EnsureOutputFolder();
            string previous=Directory.CreateDirectory(Path.Combine(root.FullName,"Trinity-v1.0.0","output")).FullName;
            var picture=Fixture();var other=Fixture(true);
            CheckOrientation(folder,picture);
            string original=Path.Combine(folder,"Trinity-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa-1.png");
            string jpeg=Path.Combine(previous,"Lights.jpg");
            foreach(var path in new[]{original,jpeg}){
                BitmapEncoder enc=path==jpeg?new JpegBitmapEncoder():new PngBitmapEncoder();
                enc.Frames.Add(BitmapFrame.Create(picture));
                using(var stream=File.Create(path))enc.Save(stream);
                var image=LibraryPreview.LoadAsync(path,152,CancellationToken.None).GetAwaiter().GetResult();
                Check(image is {PixelWidth:152,PixelHeight:96,IsFrozen:true},"bounded preview for "+Path.GetExtension(path));
                var details=LibraryPreview.WithDetails(path,152,default).GetAwaiter().GetResult();
                Check(details is {Width:912,Height:576,Movie:null,Image.PixelWidth:152},
                    "show original dimensions independently from preview size");
                var tile=Task.Run(()=>LibraryPreview.Thumbnail(image!,76,default)).GetAwaiter().GetResult();
                Check(tile is {PixelWidth:76,PixelHeight:48,IsFrozen:true},"reuse selected preview for thumbnail");
                using var exclusive=File.Open(path,FileMode.Open,FileAccess.Read,FileShare.None);
            }
            string broken=Path.Combine(folder,"incomplete.png");
            File.WriteAllBytes(broken,[1,2,3,4]);
            Check(LibraryPreview.LoadAsync(broken,160,default).GetAwaiter().GetResult()==null,"skip broken preview");
            try{library.CopyDestination(broken);throw new Exception("Allowed incomplete image");}catch(TrinityException){}
            File.WriteAllBytes(broken,new byte[48]);
            try{library.CopyDestination(broken);throw new Exception("Allowed incorrect format");}catch(TrinityException){}
            try{LibraryPreview.LoadAsync(original,160,new CancellationToken(true)).GetAwaiter().GetResult();throw new Exception("Ignored preview cancellation");}
            catch(OperationCanceledException){}
            File.Delete(broken);
            string movie=Path.Combine(folder,"Short clip.mp4");
            File.WriteAllBytes(movie,[9,8,7]);
            var before=File.ReadAllBytes(original);
            var copies=Enumerable.Range(0,2).Select(_=>UpscaleWindow.SaveToFiles(original,2,library,default).GetAwaiter().GetResult()).ToArray();
            Check(copies[0]!=copies[1] && copies.All(p=>File.ReadAllBytes(p).SequenceEqual(before)),"unique copies in Files");
            try{UpscaleWindow.SaveToFiles(original,2,library,new CancellationToken(true)).GetAwaiter().GetResult();throw new Exception("Ignored Files cancellation");}
            catch(OperationCanceledException){}
            var all=library.Scan();
            Check(all.Count==5 && Directory.GetFiles(folder).Length==4,"cancelled save leaves no pending file");
            var photo=all.Single(f=>f.FullPath==original);
            var clip=all.Single(f=>f.Video);
            windows.Display(all,original);
            Check(windows.Selected==photo && windows.Edit.Visibility==Visibility.Visible && windows.Animate.Visibility==Visibility.Visible &&
                windows.Restyle.Visibility==Visibility.Collapsed,"image actions");
            ClickNote(windows,windows.Star);Click(windows.LabelButton);
            windows.LabelText.Text="Northern lights";
            ClickNote(windows,windows.Star);
            Check(windows.LabelEditor.Visibility==Visibility.Visible && windows.LabelText.Text=="Northern lights" &&
                windows.Selected?.Favorite==false,"toggling a star keeps the unsaved label");
            ClickNote(windows,windows.Star);
            foreach(FilesWindow.Tile tile in windows.Gallery.Items)tile.Thumbnail=tile.File.Video?other:picture;
            windows.Picture.Source=picture;windows.PreviewHint.Text="";
            DrawFiles(windows,"label",output);
            ClickNote(windows,Buttons(windows.LabelEditor).Single(b=>Equals(b.Content,"Apply")));
            Check(library.Scan().Single(f=>f.Favorite).Label=="Northern lights","star and label persist");
            windows.Favorites.IsChecked=true;
            Check(windows.Gallery.Items.Count==1,"favorites filter");
            windows.Favorites.IsChecked=false;
            windows.Query.Text="nOrThErN";
            Check(windows.Gallery.Items.Count==1 && windows.Selected?.FullPath==original,"label search");
            windows.Query.Text="LIGHTS   png  2.81  northern";
            Check(windows.Gallery.Items.Count==1 && windows.Selected?.FullPath==original,"combined search in any order");
            windows.Query.Text="lights MP4";
            Check(windows.Gallery.Items.Count==0,"require every search word on the same file");
            windows.Query.Text="no match";
            Check(windows.Details.Visibility==Visibility.Collapsed && windows.Reset.Visibility==Visibility.Visible,"zero results");
            DrawFiles(windows,"no-results",output);
            Click(windows.Reset);
            windows.Kind.SelectedIndex=2;
            Check(windows.Selected==clip && windows.Edit.Visibility==Visibility.Collapsed && windows.Animate.Visibility==Visibility.Collapsed &&
                windows.Restyle.Visibility==Visibility.Visible && windows.PlayButton.Visibility==Visibility.Visible,"video actions");
            windows.Picture.Source=other;windows.PreviewHint.Text="";
            DrawFiles(windows,"video",output);
            windows.Gallery.SelectedIndex=-1;
            Check(windows.Details.Visibility==Visibility.Collapsed,"no stale actions after deselect");
            windows.Display(library.Scan(),original,true);
            windows.Release.SelectedItem="v1.0.0";
            Check(windows.Gallery.Items.Count==1 && windows.Selected?.FullPath==jpeg,"filter by prior version");
            windows.Display(library.Scan(),original,true);
            foreach(FilesWindow.Tile tile in windows.Gallery.Items)tile.Thumbnail=tile.File.Video?other:picture;
            Pump(windows.LoadSelectedPreview);
            Check(windows.FormatName.Text=="PNG" && windows.PropertiesText.Text.Contains("912 × 576")
                && windows.ActualName.Text==photo.Name && windows.ActualName.Visibility==Visibility.Visible,
                "labels retain an identifiable filename and image details");
            Check(FilesWindow.ImageKey(photo)!=FilesWindow.ImageKey(photo with {Identity="changed"}),
                "replaced file cannot use an earlier cached preview");
            DrawFiles(windows,"gallery",output);
            TestCatalogWarning(windows,library,Path.Combine(root.FullName,"test.json"),original,picture,output);
            var javaStars=Path.Combine(Path.GetDirectoryName(folder)!,"library-stars.json");
            const string catalog="""{"version":1,"ids":["aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"]}""";
            File.WriteAllText(javaStars,catalog);
            windows.DisplayScan(library.ScanWithStatus(),original,true);
            windows.Favorites.IsChecked=true;
            Check(windows.Selected is { Favorite:true, JavaFavorite:true } && windows.Gallery.Items.Count==1 &&
                  ((FilesWindow.Tile)windows.Gallery.SelectedItem).Star.Contains("Both") &&
                  windows.JavaNote.Visibility==Visibility.Visible,"one entry with both stars");
            ClickNote(windows,windows.Star);
            Check(windows.Selected is { Favorite:false, JavaFavorite:true, Label:"Northern lights" } &&
                  windows.Gallery.Items.Count==1 && ((FilesWindow.Tile)windows.Gallery.SelectedItem).Star.Contains("Java") &&
                  windows.Notice.Text.Contains("Java") && windows.Star.ToolTip.ToString()!.Contains("Add to Native"),
                  "unstar in Native leaves Java favorite visible with explanation");
            ((FilesWindow.Tile)windows.Gallery.SelectedItem).Thumbnail=picture;
            windows.Picture.Source=picture;windows.PreviewHint.Text="";
            DrawFiles(windows,"java-favorite",output);
            ClickNote(windows,windows.Star);
            Check(windows.Selected is { Favorite:true, JavaFavorite:true } &&
                  File.ReadAllText(javaStars)==catalog,"restar without editing Java");
            windows.Display(library.Scan(),movie,true);
            Check(windows.Selected?.FullPath==movie && windows.JavaNote.Visibility==Visibility.Collapsed,"clear stale Java marker");
            var many=Enumerable.Range(1,28).Select(i=>photo with{FullPath=Path.Combine(folder,$"photo-{i:D2}.png"),Size=i}).ToList();
            windows.Display(many);
            Check(windows.Pager.Visibility==Visibility.Visible && windows.Gallery.Items.Count==24,"bounded page");
            Click(windows.Next);
            Check(windows.Gallery.Items.Count==4 && !windows.Next.IsEnabled,"last page");
            Click(windows.Previous);
            windows.Sort.SelectedIndex=3;
            Check(((FilesWindow.Tile)windows.Gallery.Items[0]).File.Size==28 && windows.Selected?.Size==28 &&
                !windows.Previous.IsEnabled,"sort starts on the largest item across multiple pages");

            studio.Prompt.Text="Keep this text";studio.Seed.Text="0";
            Check(studio.UseLibraryFile(library,photo,1,picture),"file to edit");
            try{
                studio.UseLibraryFile(library,photo,1,null);
                throw new Exception("Unreadable selection replaced a Files handoff.");
            }catch(TrinityException){
                Check(studio.Output.Source==picture,"unreadable Files source keeps the original draft");
            }
            Check(studio.PickedFile.Text==photo.Name && studio.Output.Source==picture && !studio.Save.IsEnabled,"show draft without stale job actions");
            studio.Prompt.Text="Keep the colors";studio.Seed.Text="7";studio.LocalOnly.IsChecked=false;
            Check(studio.UseLibraryFile(library,photo,2,picture),"file to animate");
            studio.Prompt.Text="Slow zoom";
            Check(studio.Request().Mode=="image-to-video" && studio.LocalOnly.IsChecked==true,"private animation");
            Check(studio.UseLibraryFile(library,clip,3,other),"file to video grade");
            studio.Prompt.Text="Cool grade";
            Check(studio.Request().Mode=="video-to-video" && studio.LocalOnly.IsChecked==true && studio.Output.Source==other,"private video");
            Check(!studio.UseLibraryFile(library,clip,2,other) && !studio.UseLibraryFile(library,photo,3,picture),"reject incompatible source");
            Check(!studio.UseLibraryFile(library,all.Single(f=>f.FullPath==jpeg),1,picture),"no unconfirmed replacement");
            Check(studio.UseLibraryFile(library,photo,1,picture) && studio.Request().Mode=="image-to-image" &&
                studio.Prompt.Text=="Keep the colors" && studio.Seed.Text=="7" && studio.LocalOnly.IsChecked==true,"draft preserved and private on reselection");
            Draw(studio,1200,740,"files-draft",output);
            Click(studio.ClearSource);
            Check(studio.Output.Source==null && studio.Empty.Visibility==Visibility.Visible,"clearing source clears preview");
            Click(studio.Modes.Children.OfType<Button>().First());
            Check(studio.Prompt.Text=="Keep this text" && studio.Seed.Text=="0","keep text draft");
            Check(before.SequenceEqual(File.ReadAllBytes(original)),"original unchanged");
            string external=Path.Combine(root.FullName,"Lights.jpg");
            File.Copy(jpeg,external);
            string import=library.CopyDestination(external);
            UpscaleWindow.SaveNew(external,import,default).GetAwaiter().GetResult();
            Check(library.Scan().Any(f=>f.FullPath==import) && File.Exists(external) &&
                File.ReadAllBytes(external).SequenceEqual(File.ReadAllBytes(import)) &&
                library.CopyDestination(external)!=import,"import includes original bytes and avoids collisions");
            var cancelled=library.CopyDestination(external);
            try{UpscaleWindow.SaveNew(external,cancelled,new CancellationToken(true)).GetAwaiter().GetResult();throw new Exception("Ignored import cancellation");}
            catch(OperationCanceledException){}
            Check(!File.Exists(cancelled) && !Directory.EnumerateFiles(folder,"*.tmp").Any() &&
                File.ReadAllBytes(external).SequenceEqual(File.ReadAllBytes(jpeg)),"cancelled import leaves original and no partial copy");
            CheckPendingLabel(client,library,import,jpeg,output);
            CheckNoteSaving(client,library,copies[0],output);
            CheckFileCopies(client,Path.Combine(root.FullName,"copy-checks"),output);
            CheckLargeGallery(client,library,output);
            CheckGalleryBrowse(client,Path.Combine(root.FullName,"browse-checks"),output);
            Console.WriteLine("Passed Files gallery, previews, resizing, search, filters, page navigation, labels, import, safe copies and private workflow handoffs.");
        }finally{
            if(root.Parent?.FullName==Path.TrimEndingDirectorySeparator(Path.GetTempPath()) &&
               root.Name.StartsWith("trinity-files-") && !root.Attributes.HasFlag(FileAttributes.ReparsePoint))root.Delete(true);
        }
    }
}
