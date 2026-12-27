package com.hacklab.best_auction.ui

import org.geysermc.cumulus.form.CustomForm
import org.geysermc.cumulus.form.SimpleForm
import org.geysermc.cumulus.form.impl.custom.CustomFormDefinition
import org.geysermc.cumulus.form.impl.simple.SimpleFormDefinition
import kotlin.test.*

class CumulusFormsTest {
    private val bridge = CumulusForms(javaClass.classLoader)

    @Test
    fun simpleFormButtonsKeepIconsAndSelectionOrder() {
        val choices = mutableListOf<Int>()
        val builder = bridge.menu("Menu", "Body", listOf("First" to "textures/items/apple", "Second" to null)) {
            choices.add(it)
        } as SimpleForm.Builder
        val form = builder.build()
        assertEquals("Menu", form.title())
        assertEquals("Body", form.content())
        assertNotNull(assertNotNull(form.buttons()[0]).image())
        assertNull(assertNotNull(form.buttons()[1]).image())
        SimpleFormDefinition.instance().handleFormResponse(form, "1")
        assertEquals(listOf(1), choices)
    }

    @Test
    fun searchAndBidReadTheCorrectField() {
        val responses = mutableListOf<String>()
        val search = bridge.text("Search", null, "Item", "", "") { responses.add(it) } as CustomForm.Builder
        val bid = bridge.text("Bid", "Seller", "Amount", "1k", "50") { responses.add(it) } as CustomForm.Builder
        CustomFormDefinition.instance().handleFormResponse(search.build(), """["red apple"]""")
        CustomFormDefinition.instance().handleFormResponse(bid.build(), """[null,"1.5k"]""")
        assertEquals(listOf("red apple", "1.5k"), responses)
    }

    @Test
    fun closingTheFormDoesNotSubmit() {
        val builder = bridge.text("Search", null, "Item", "", "") { fail("Submitted") } as CustomForm.Builder
        CustomFormDefinition.instance().handleFormResponse(builder.build(), "null")
    }
}
