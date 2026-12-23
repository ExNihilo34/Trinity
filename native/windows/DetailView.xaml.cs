using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace TrinityNative;

public partial class DetailView : UserControl
{
    BitmapSource? primary, comparison;
    string first="",second="";
    bool alternate;
    Point? drag;
    Vector offset;
    IInputElement? previous;
    readonly MatrixTransform placement=new();
    internal bool Fitting {get;private set;}=true;
    internal double Scale {get;private set;}=1;
    internal Rect Bounds {get;private set;}=Rect.Empty;
    internal bool Opened=>Visibility==Visibility.Visible;
    internal event Action<int>? Browse;
    double Dpi=>VisualTreeHelper.GetDpi(Stage).DpiScaleX;
    double FitScale=>Math.Min(Stage.ActualWidth/Photo.Width,Stage.ActualHeight/Photo.Height)*Dpi;
    double Minimum=>Math.Min(1,FitScale);
    double Maximum=>Math.Max(8,FitScale*2);

    public DetailView(){
        InitializeComponent();
        Photo.RenderTransform=placement;
    }

    // Keep an in-memory snapshot of the displayed previews. Inspecting a draft
    // must never fetch a file that has since been replaced or start a render.
    internal void Open(BitmapSource image,string title,BitmapSource? other=null,string otherTitle=""){
        if(Opened)return;
        previous=Keyboard.FocusedElement;
        primary=image;comparison=other;
        first=title;second=otherTitle;alternate=false;
        Other.Visibility=other==null?Visibility.Collapsed:Visibility.Visible;
        Visibility=Visibility.Visible;
        Display(true);
        Stage.Focus();
    }

    internal void Close(){
        if(!Opened)return;
        Stage.ReleaseMouseCapture();
        Visibility=Visibility.Collapsed;
        Photo.Source=primary=comparison=null;
        Navigation.Visibility=PreviewStatus.Visibility=Visibility.Collapsed;
        ZoomBar.IsEnabled=true;
        Bounds=Rect.Empty;
        if(previous is UIElement {IsVisible:true,IsEnabled:true} control)control.Focus();
        previous=null;
    }

    internal void Position(int index,int total){
        Navigation.Visibility=Visibility.Visible;
        PreviousFile.IsEnabled=index>0;
        NextFile.IsEnabled=index+1<total;
        IndexText.Text=$"{index+1:N0} / {total:N0}";
        DetailClose.ToolTip="Return to Files   ·   Esc";
    }
    void Step(object sender,RoutedEventArgs e)=>Move(sender==PreviousFile?-1:1);
    void Move(int step){
        if(Navigation.Visibility==Visibility.Visible && (step<0?PreviousFile:NextFile).IsEnabled)Browse?.Invoke(step);
    }
    internal void GalleryPicture(string title,BitmapSource? picture,bool loading=false){
        if(!Opened)return;
        Stage.ReleaseMouseCapture();
        DetailTitle.Text=first=title;
        Photo.Source=primary=picture;
        Bounds=Rect.Empty;
        ZoomBar.IsEnabled=picture!=null;
        PreviewStatus.Visibility=picture==null?Visibility.Visible:Visibility.Collapsed;
        if(picture!=null){Display(true);return;}
        Level.Text="—";
        DetailSize.Text="Files";
        StatusTitle.Text=loading?"Loading preview…":"Preview unavailable";
        StatusHint.Text=loading?"":"Choose another file or return to Files and refresh.";
    }

    void Display(bool reset){
        var picture=alternate?comparison!:primary!;
        Photo.Source=picture;
        Photo.Width=picture.PixelWidth;
        Photo.Height=picture.PixelHeight;
        DetailTitle.Text=alternate?second:first;
        DetailSize.Text=$"Preview   ·   {picture.PixelWidth} × {picture.PixelHeight} px";
        Other.Content="Show "+(alternate?first:second);
        if(reset)Fit();else Draw();
    }

    void Draw(){
        if(!Opened || Photo.Source==null || Stage.ActualWidth<=0 || Stage.ActualHeight<=0)return;
        Scale=Fitting?FitScale:Math.Clamp(Scale,Minimum,Maximum);
        double k=Scale/Dpi;
        double w=Photo.Width*k,h=Photo.Height*k;
        double left=(Stage.ActualWidth-w)/2,top=(Stage.ActualHeight-h)/2;
        double dx=Math.Max(0,-left),dy=Math.Max(0,-top);
        offset=new Vector(Math.Clamp(offset.X,-dx,dx),Math.Clamp(offset.Y,-dy,dy));
        Bounds=new Rect(left+offset.X,top+offset.Y,w,h);
        placement.Matrix=new Matrix(k,0,0,k,Bounds.Left,Bounds.Top);
        RenderOptions.SetBitmapScalingMode(Photo,Scale>=1?BitmapScalingMode.NearestNeighbor:BitmapScalingMode.HighQuality);
        Stage.Cursor=dx>0 || dy>0?Cursors.Hand:Cursors.Arrow;
        Level.Text=$"{Scale*100:N0}%";
        FitView.Foreground=(Brush)FindResource(Fitting?"Ice":"Fg");
        ActualPixels.Foreground=(Brush)FindResource(!Fitting && Scale==1?"Ice":"Fg");
        ZoomOut.IsEnabled=Scale>Minimum+.00001;
        ZoomIn.IsEnabled=Scale<Maximum-.00001;
    }

    void Fit(){Fitting=true;offset=default;Draw();}
    void Resized(object sender,SizeChangedEventArgs e)=>Draw();
    protected override void OnDpiChanged(DpiScale oldDpi,DpiScale newDpi){
        base.OnDpiChanged(oldDpi,newDpi);
        if(Stage!=null)Draw();
    }
    internal void Zoom(double next,Point? pivot=null){
        if(!Opened || Bounds.IsEmpty)return;
        var goal=Math.Clamp(next,Minimum,Maximum);
        var center=new Point(Stage.ActualWidth/2,Stage.ActualHeight/2);
        Vector anchor=(pivot??center)-center;
        offset=anchor+(offset-anchor)*(goal/Scale);
        Scale=goal;Fitting=false;Draw();
    }
    internal void Pan(double x,double y){offset+=new Vector(x,y);Draw();}
    void FitPicture(object sender,RoutedEventArgs e)=>Fit();
    void Actual(object sender,RoutedEventArgs e)=>Zoom(1);
    void Smaller(object sender,RoutedEventArgs e)=>Zoom(Scale/1.5);
    void Larger(object sender,RoutedEventArgs e)=>Zoom(Scale*1.5);
    void Swap(object? sender,RoutedEventArgs? e){
        if(comparison==null || primary==null)return;
        alternate=!alternate;
        Display(comparison.PixelWidth!=primary.PixelWidth || comparison.PixelHeight!=primary.PixelHeight);
    }
    void Exit(object sender,RoutedEventArgs e)=>Close();
    void Wheel(object sender,MouseWheelEventArgs e){
        Zoom(Scale*Math.Pow(1.2,e.Delta/120d),e.GetPosition(Stage));
        e.Handled=true;
    }
    void StartPan(object sender,MouseButtonEventArgs e){
        Stage.Focus();
        if(e.ClickCount==2){if(Fitting)Zoom(1,e.GetPosition(Stage));else Fit();}
        else if(Stage.CaptureMouse())drag=e.GetPosition(Stage);
        e.Handled=true;
    }
    void Drag(object sender,MouseEventArgs e){
        if(drag is not {} last)return;
        if(e.LeftButton!=MouseButtonState.Pressed){Stage.ReleaseMouseCapture();return;}
        var now=e.GetPosition(Stage);
        Pan(now.X-last.X,now.Y-last.Y);drag=now;
    }
    void FinishPan(object sender,MouseButtonEventArgs e)=>Stage.ReleaseMouseCapture();
    void LostPan(object sender,MouseEventArgs e)=>drag=null;
    internal bool HandleKey(Key key){
        if(!Opened)return false;
        switch(key){
            case Key.Escape:Close();break;
            case Key.PageUp:Move(-1);break;
            case Key.PageDown:Move(1);break;
            case Key.D0:case Key.NumPad0:Fit();break;
            case Key.D1:case Key.NumPad1:Zoom(1);break;
            case Key.OemPlus:case Key.Add:Zoom(Scale*1.5);break;
            case Key.OemMinus:case Key.Subtract:Zoom(Scale/1.5);break;
            case Key.Left:Pan(45,0);break;
            case Key.Right:Pan(-45,0);break;
            case Key.Up:Pan(0,45);break;
            case Key.Down:Pan(0,-45);break;
            case Key.C:Swap(null,null);break;
            default:return false;
        }
        return true;
    }
}
