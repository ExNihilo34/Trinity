using System;
using System.Buffers.Binary;
using System.IO;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Nodes;
using Microsoft.Win32.SafeHandles;

// Exercises the file-format and transfer code only. The zero payload has no trained weights.
internal static class SyntheticCheckpoint
{
    internal static (byte[] Header, long Total) Build()
    {
        var root = new JsonObject { ["__metadata__"] = new JsonObject() };
        long offset = 0;
        void Tensor(string name, params int[] dimensions)
        {
            long bytes = 2; // F16
            foreach (int side in dimensions) bytes *= side;
            root.Add(name, new JsonObject
            {
                ["dtype"] = "F16",
                ["shape"] = JsonSerializer.SerializeToNode(dimensions),
                ["data_offsets"] = new JsonArray(offset, offset + bytes)
            });
            offset += bytes;
        }

        const string network = "model.diffusion_model.";
        const string decoder = "first_stage_model.";
        const string text = "cond_stage_model.transformer.text_model.";
        Tensor(network + "input_blocks.0.0.weight", 320, 4, 3, 3);
        Tensor(network + "input_blocks.1.1.transformer_blocks.0.attn2.to_k.weight", 320, 768);
        Tensor(network + "out.2.weight", 4, 320, 3, 3);
        Tensor(decoder + "decoder.conv_out.weight", 3, 128, 3, 3);
        Tensor(text + "embeddings.token_embedding.weight", 49408, 768);
        for (int i = 3; i < 686; i++) Tensor(network + "fixture." + i, 1);
        for (int i = 1; i < 248; i++) Tensor(decoder + "fixture." + i, 1);
        for (int i = 1; i < 196; i++) Tensor(text + "fixture." + i, 1);
        Tensor("fixture.padding", checked((int)((1_500_000_000 - offset) / 2)));
        byte[] header = JsonSerializer.SerializeToUtf8Bytes(root);
        return (header, 8 + header.Length + offset);
    }

    [DllImport("kernel32.dll", SetLastError = true)]
    static extern bool DeviceIoControl(SafeFileHandle file, uint code, IntPtr input, int inputSize,
        IntPtr output, int outputSize, out int returned, IntPtr overlapped);

    internal static void Write(string path, byte[] header, long total)
    {
        using var stream = new FileStream(path, FileMode.CreateNew, FileAccess.Write, FileShare.None);
        const uint SetSparse = 0x000900C4;
        if (OperatingSystem.IsWindows() &&
            !DeviceIoControl(stream.SafeFileHandle, SetSparse, IntPtr.Zero, 0, IntPtr.Zero, 0, out _, IntPtr.Zero))
            Console.WriteLine("Sparse storage unavailable. The test fixture will occupy its full size.");
        Span<byte> size = stackalloc byte[8];
        BinaryPrimitives.WriteInt64LittleEndian(size, header.Length);
        stream.Write(size);
        stream.Write(header);
        stream.SetLength(total);
    }
}
