// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm;
import android.os.ParcelFileDescriptor;

interface ITextModel {
    // A non-null name is returned only after the requested backend completed
    // a real model run. The caller chooses any fallback explicitly.
    @nullable String open(in ParcelFileDescriptor weights, int vocabulary, int layers, int backend);
    // With targets, return one score per row. Without targets, return the final
    // logits for one row or (token ID, probability) per row for a phrase batch.
    float[] infer(in long[] ids, int rows, in int[] targets);
}
