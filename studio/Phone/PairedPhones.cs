using System.IO;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.Json;
using Trinity.Engine;

namespace Trinity.Phone;

public sealed record PairedPhone(string Id, string Name, string TokenHash, DateTime Added);

/// <summary>
/// This PC's certificate and the phones that may use it. Windows encrypts the file for this account,
/// and a phone's own key is never stored, only its fingerprint.
/// </summary>
internal sealed class PairedPhones : IDisposable
{
    sealed record Saved(byte[] Certificate, List<PairedPhone> Phones);
    internal const string Alphabet = "ABCDEFGHJKMNPQRSTUVWXYZ23456789";
    internal static readonly TimeSpan CodeLife = TimeSpan.FromMinutes(5);
    const int MaximumPhones = 8, MaximumTries = 5;
    readonly string path;
    readonly Lock gate = new();
    Saved saved;
    string code = "";
    DateTime expires;
    int tries;

    internal X509Certificate2 Certificate { get; }
    internal string Fingerprint { get; }
    internal event Action? Changed;

    internal PairedPhones(string folder)
    {
        path = Path.Combine(folder, "phones.dat");
        saved = Read() ?? new(NewCertificate(), []);
        // Windows needs a stored key to answer a secure connection. Disposing the certificate removes it again.
        Certificate = X509CertificateLoader.LoadPkcs12(saved.Certificate, null, X509KeyStorageFlags.UserKeySet);
        Fingerprint = Certificate.GetCertHashString(HashAlgorithmName.SHA256);
        if (!File.Exists(path)) Write(saved);
    }

    internal PairedPhone[] Phones { get { lock (gate) return [.. saved.Phones]; } }

    Saved? Read()
    {
        try
        {
            if (!File.Exists(path)) return null;
            byte[] plain = ProtectedData.Unprotect(File.ReadAllBytes(path), null, DataProtectionScope.CurrentUser);
            return JsonSerializer.Deserialize<Saved>(plain) is { Certificate.Length: > 0, Phones: not null } value ? value : null;
        }
        catch (Exception ex) when (ex is CryptographicException or JsonException)
        {
            // Copied from another PC or account. It cannot be opened here, so every phone has to pair again.
            File.Move(path, path + ".unreadable", true);
            return null;
        }
    }

    void Write(Saved value)
    {
        Directory.CreateDirectory(Path.GetDirectoryName(path)!);
        byte[] secret = ProtectedData.Protect(JsonSerializer.SerializeToUtf8Bytes(value), null, DataProtectionScope.CurrentUser);
        string temp = path + ".tmp";
        File.WriteAllBytes(temp, secret);
        File.Move(temp, path, true);
        saved = value;
    }

    static byte[] NewCertificate()
    {
        using var key = ECDsa.Create(ECCurve.NamedCurves.nistP256);
        var request = new CertificateRequest("CN=Trinity on this PC", key, HashAlgorithmName.SHA256);
        request.CertificateExtensions.Add(new X509BasicConstraintsExtension(false, false, 0, true));
        request.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature, true));
        request.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension([new("1.3.6.1.5.5.7.3.1")], false));
        using var certificate = request.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1), DateTimeOffset.UtcNow.AddYears(10));
        return certificate.Export(X509ContentType.Pkcs12);
    }

    /// <summary>A code to type on the phone. It works once, for five minutes.</summary>
    internal (string Code, DateTime Expires) NewCode()
    {
        lock (gate)
        {
            code = RandomNumberGenerator.GetString(Alphabet, 12);
            expires = DateTime.UtcNow + CodeLife;
            tries = 0;
            return ($"{code[..4]}-{code[4..8]}-{code[8..]}", expires);
        }
    }
    internal void DropCode() { lock (gate) code = ""; }

    static byte[] Proof(string code, string who, string fingerprint) =>
        HMACSHA256.HashData(Encoding.UTF8.GetBytes(code), Encoding.UTF8.GetBytes($"trinity-{who}|{fingerprint}"));

    /// <summary>
    /// The phone proves it knows the code for the certificate it really sees, so nobody in between can take part.
    /// </summary>
    internal (string Token, string Proof)? Pair(string name, string proof)
    {
        lock (gate)
        {
            if (code == "" || DateTime.UtcNow >= expires) return null;
            if (++tries > MaximumTries) { code = ""; return null; }
            byte[] given;
            try { given = Convert.FromHexString(proof); } catch (FormatException) { return null; }
            if (!CryptographicOperations.FixedTimeEquals(given, Proof(code, "phone", Fingerprint))) return null;
            if (saved.Phones.Count >= MaximumPhones) throw new TrinityException("Eight phones are paired already. Remove one on the PC first.");
            string token = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(32));
            string answer = Convert.ToHexStringLower(Proof(code, "pc", Fingerprint));
            string label = new([.. name.Where(c => !char.IsControl(c)).Take(40)]);
            Write(saved with { Phones = [.. saved.Phones, new(Guid.NewGuid().ToString("N"), label.Trim() is { Length: > 0 } n ? n : "iPhone", Hash(token), DateTime.UtcNow)] });
            code = "";
            Changed?.Invoke();
            return (token, answer);
        }
    }

    static string Hash(string token) => Convert.ToHexString(SHA256.HashData(Encoding.UTF8.GetBytes(token)));

    internal PairedPhone? Find(string token)
    {
        if (token.Length != 64) return null;
        byte[] hash = Encoding.ASCII.GetBytes(Hash(token));
        lock (gate) return saved.Phones.FirstOrDefault(p => CryptographicOperations.FixedTimeEquals(hash, Encoding.ASCII.GetBytes(p.TokenHash)));
    }

    internal void Remove(string id)
    {
        lock (gate) Write(saved with { Phones = [.. saved.Phones.Where(p => p.Id != id)] });
        Changed?.Invoke();
    }

    public void Dispose() => Certificate.Dispose();
}
