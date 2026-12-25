package dev.pocketllama.photo;

import android.util.Size;

import java.io.IOException;

public final class CameraModeTests {
    public static void run() throws Exception {
        Size tooLarge = new Size(8000, 6000);
        Size camera = new Size(4032, 3024);
        Size tall = new Size(1080, 1920);
        Size wide = new Size(1920, 1080);
        Size standard = new Size(1440, 1080);
        Size low = new Size(320, 240);
        Size[] sizes = {tooLarge, tall, low, camera, wide, standard};
        verify(ScanCamera.choose(sizes, true, 4. / 3).equals(camera));
        verify(ScanCamera.choose(sizes, false, 4. / 3).equals(standard));
        verify(ScanCamera.choose(sizes, false, 16. / 9).equals(wide));
        verify(ScanCamera.choose(sizes, false, 9. / 16).equals(tall));
        verify(ScanCamera.choose(new Size[] {low}, false, 4. / 3).equals(low));
        for (int density : new int[] {1, 2, 3, 4}) {
            verify(ScanViewport.sideWidth(364 * density, 740 * density, density) == 0);
            verify(ScanViewport.sideWidth(410 * density, 270 * density, density) == 0);
            int rail = ScanViewport.sideWidth(750 * density, 330 * density, density);
            verify(rail >= 216 * density && rail <= 336 * density);
        }
        for (int width : new int[] {224, 364, 640, 1024})
            for (int height : new int[] {160, 300, 700}) {
                for (int angle : new int[] {0, 90, 180, 270}) {
                    Size stage = ScanViewport.fit(standard, angle, width, height);
                    int w = stage.getWidth(), h = stage.getHeight();
                    double ratio = angle % 180 == 0 ? 4. / 3 : 3. / 4;
                    verify(w > 0 && h > 0 && w <= width && h <= height);
                    verify((w == width || h == height) && Math.abs(w - h * ratio) <= 1);
                }
            }
        for (Size[] invalid : new Size[][] {null, {}, {tooLarge}, {new Size(0, 1)}}) {
            try {
                ScanCamera.choose(invalid, true, 4. / 3);
                throw new AssertionError("Unbounded camera mode accepted");
            } catch (IOException expected) {
                /* No safe mode */
            }
        }
    }

    private static void verify(boolean ok) {
        if (!ok) throw new AssertionError("Unexpected camera mode");
    }
}
