// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm;
import android.os.ParcelFileDescriptor;

interface ITextModel {
    boolean open(in ParcelFileDescriptor weights, int vocabulary);
    float[] infer(in long[] ids, int rows, in int[] targets);
}
