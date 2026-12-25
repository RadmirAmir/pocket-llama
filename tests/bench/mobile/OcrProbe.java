package dev.pocketllama.photo;

import java.io.*;
import java.nio.*;
import java.util.*;

public class OcrProbe {
    public static OcrEngine mode(File dir, String mode) {
        return new OcrEngine(dir, OcrBatchPolicy.Mode.valueOf(mode));
    }

    public static void detector(OcrRaster image, FloatBuffer result, int w, int h)
            throws Exception {
        image.detector(result, w, h);
    }

    public static void recognizer(
            OcrRaster image, FloatBuffer result, OcrGeometry.Box box, int width, int stride) {
        image.recognizer(result, 0, box, width, stride);
    }
}
