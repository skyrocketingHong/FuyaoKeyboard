// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm;
import android.os.SharedMemory;

// Only fixed, bounded matrix operations cross the isolated process boundary.
// No ONNX files, text, filesystem paths or executable code are accepted here.
interface IProjectionDevice {
    String start(int backend, in SharedMemory arena, int graphLayers, String cacheKey);
    int prepare(int inner, int columns);
    boolean multiply(int slot, int rows, int zero);
    boolean upload(int bytes);
    boolean forward(int past, int count, int first, int shared, int span);
    String verified();
    String failure();
    void close();
}
