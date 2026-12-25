using System.IO;
using System.Text;

namespace Trinity.Engine;

/// <summary>Writes an original ambient score as a WAV file. The same words always give the same music.</summary>
internal static class Score
{
    const int Rate = 48000;
    static readonly int[][] Progressions = [[0, 5, 3, 4], [0, 3, 5, 4], [5, 3, 0, 4], [0, 4, 5, 3]];
    static readonly int[] Major = [0, 2, 4, 5, 7, 9, 11], Minor = [0, 2, 3, 5, 7, 8, 10];

    internal static void Write(string path, double seconds, string words, CancellationToken ct)
    {
        if (seconds is <= 0 or > 1200) throw new TrinityException("Music can be up to 20 minutes long.");
        // A stable hash, because string.GetHashCode changes on every launch.
        uint seed = 2166136261;
        foreach (char c in words) seed = (seed ^ c) * 16777619;
        var random = new Random((int)(seed & int.MaxValue));
        int[] scale = random.Next(2) == 0 ? Major : Minor;
        int[] chords = Progressions[random.Next(Progressions.Length)];
        double root = 110 * Math.Pow(2, random.Next(-3, 5) / 12d);
        double Pitch(int degree) => root * Math.Pow(2, scale[(degree % 7 + 7) % 7] / 12d + Math.Floor(degree / 7d));
        const double bar = 4;
        int total = (int)(seconds * Rate);
        var left = new float[total];
        var right = new float[total];

        void Note(double start, double length, double hz, double gain, double pan, bool bell)
        {
            int from = (int)(start * Rate), count = (int)(length * Rate);
            double lg = gain * Math.Sqrt(1 - pan), rg = gain * Math.Sqrt(pan), step = 2 * Math.PI * hz / Rate;
            for (int i = Math.Max(0, -from); i < count && from + i < total; i++)
            {
                double t = (double)i / count, phase = i * step;
                double envelope = bell ? Math.Exp(-5 * t) * Math.Min(1, i / 240d) : Math.Pow(Math.Sin(Math.PI * t), .7);
                double wave = bell ? Math.Sin(phase) + .35 * Math.Sin(phase * 2.01) * Math.Exp(-9 * t)
                    : Math.Sin(phase) + .4 * Math.Sin(phase * 1.003) + .22 * Math.Sin(phase * 2) + .08 * Math.Sin(phase * 3);
                left[from + i] += (float)(wave * envelope * lg);
                right[from + i] += (float)(wave * envelope * rg);
            }
        }

        for (int index = 0; index * bar < seconds; index++)
        {
            ct.ThrowIfCancellationRequested();
            int chord = chords[index % chords.Length];
            double start = index * bar - .8;
            Note(start, bar + 1.6, Pitch(chord) / 2, .16, .5, false);
            for (int voice = 0; voice < 3; voice++)
                Note(start, bar + 1.6, Pitch(chord + voice * 2), .075, .25 + voice * .25, false);
            for (int beat = 0; beat < 8; beat++)
                if (random.NextDouble() < .46)
                    Note(index * bar + beat * .5, 2.2, Pitch(chord + random.Next(4) * 2 + 7), .05, random.NextDouble() * .7 + .15, true);
        }

        float peak = .001f;
        for (int i = 0; i < total; i++) peak = Math.Max(peak, Math.Max(Math.Abs(left[i]), Math.Abs(right[i])));
        float level = Math.Min(3, .7f / peak);
        using var output = new BinaryWriter(new FileStream(path, FileMode.CreateNew, FileAccess.Write), Encoding.ASCII);
        output.Write("RIFF"u8); output.Write(36 + total * 4); output.Write("WAVEfmt "u8);
        output.Write(16); output.Write((short)1); output.Write((short)2); output.Write(Rate); output.Write(Rate * 4);
        output.Write((short)4); output.Write((short)16); output.Write("data"u8); output.Write(total * 4);
        for (int i = 0; i < total; i++)
        {
            output.Write((short)(left[i] * level * 32767));
            output.Write((short)(right[i] * level * 32767));
        }
    }
}
