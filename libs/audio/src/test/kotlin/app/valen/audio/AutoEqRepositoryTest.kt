/* SPDX-License-Identifier: GPL-3.0-only */
package app.valen.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class AutoEqRepositoryTest {
    @Test
    fun parseIndexExtractsSortedModelsAndForms() {
        val markdown = """
            - [Moondrop Blessing 2](./crinacle/711%20in-ear/Moondrop%20Blessing%202) by crinacle on 711 in-ear
            - [Sennheiser HD 600](./oratory1990/over-ear/Sennheiser%20HD%20600) by oratory1990 on Harman over-ear
            - [Apple EarPods](./oratory1990/earbud/Apple%20EarPods) by oratory1990 on earbud
        """.trimIndent()

        val models = AutoEqRepository.parseIndex(markdown)
        assertEquals(3, models.size)
        assertEquals("Apple EarPods", models[0].name)
        assertEquals(HeadphoneForm.Earbud, models[0].form)
        assertEquals("Moondrop Blessing 2", models[1].name)
        assertEquals(HeadphoneForm.InEar, models[1].form)
        assertEquals("crinacle", models[1].entries.first().source)
        assertEquals("Sennheiser HD 600", models[2].name)
        assertEquals(HeadphoneForm.OverEar, models[2].form)
    }
}
