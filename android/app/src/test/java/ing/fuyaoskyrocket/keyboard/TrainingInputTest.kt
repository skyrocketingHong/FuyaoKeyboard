// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.lm

import org.junit.Assert.*
import org.junit.Test

class TrainingInputTest {
    @Test fun overlappingImeTeardownCannotReleaseTheNewInputView() {
        val oldView = Any()
        val newView = Any()
        try {
            PersonalTraining.beginInput(oldView)
            assertTrue(PersonalTraining.typing)
            PersonalTraining.beginInput(newView)
            PersonalTraining.finishInput(oldView)
            assertTrue(PersonalTraining.typing)
            PersonalTraining.finishInput(newView)
            PersonalTraining.finishInput(newView)
            assertFalse(PersonalTraining.typing)
        } finally {
            PersonalTraining.finishInput(oldView)
            PersonalTraining.finishInput(newView)
        }
    }
}
