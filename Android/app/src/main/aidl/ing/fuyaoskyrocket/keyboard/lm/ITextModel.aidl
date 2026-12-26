// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm;
import android.os.ParcelFileDescriptor;
import android.os.SharedMemory;
import ing.fuyaoskyrocket.keyboard.lm.IProjectionDevice;

interface ITextModel {
    // Success is returned only after the requested backend completed
    // a real model run. The caller chooses any fallback explicitly.
    boolean open(in ParcelFileDescriptor weights, int vocabulary, int layers, int backend,
                 @nullable IProjectionDevice device, in @nullable SharedMemory arena,
                 boolean specialized, in @nullable ParcelFileDescriptor tensors);
    boolean openJoint(in ParcelFileDescriptor graph);
    boolean openDraft(in ParcelFileDescriptor graph);
    float[] draft(long scope);
    float[] rank(in long[] packed);
    String failure();
    void close();
    // With targets, return one score per row. Without targets, return the final
    // logits for one row or (token ID, probability) per row, top 3 with a joint graph.
    float[] infer(in long[] ids, int rows, in int[] targets, long scope);
    void forget(long scope);
}
