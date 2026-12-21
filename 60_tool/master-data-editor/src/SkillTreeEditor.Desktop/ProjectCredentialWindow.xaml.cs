using System.Windows;
using System.Windows.Input;

namespace SkillTreeEditor.Desktop;

internal partial class ProjectCredentialWindow : Window
{
    private string password;

    internal ProjectCredentialWindow(ProjectEnvironment.LocalCredential connection)
    {
        InitializeComponent();
        var db = connection.Database;
        Database.Text = $"{db.Server}  /  {db.Name}";
        SourceFile.Text = $"{db.Source}  ({db.Key})";
        Account.Text = $"ユーザー名　{db.User}　　{db.Authentication}";
        password = connection.Password;
        var mask = Secret.Text;
        void Conceal() => Secret.Text = mask;

        Reveal.PreviewMouseLeftButtonDown += (_, e) =>
        {
            e.Handled = true;
            if (IsActive && Reveal.IsMouseOver && Reveal.CaptureMouse()) Secret.Text = password;
        };
        Reveal.PreviewMouseLeftButtonUp += (_, _) =>
        {
            Conceal();
            Reveal.ReleaseMouseCapture();
        };
        Reveal.MouseLeave += (_, _) => Conceal();
        Reveal.MouseMove += (_, e) =>
        {
            if (!new Rect(Reveal.RenderSize).Contains(e.GetPosition(Reveal))) Conceal();
        };
        Reveal.LostMouseCapture += (_, _) => Conceal();
        Reveal.PreviewKeyDown += (_, e) =>
        {
            if (IsActive && e.Key == Key.Space && !e.IsRepeat) Secret.Text = password;
        };
        Reveal.PreviewKeyUp += (_, _) => Conceal();
        Reveal.LostKeyboardFocus += (_, _) => Conceal();
        Deactivated += (_, _) => Conceal();
        Closed += (_, _) => { Conceal(); password = ""; };
    }
}
