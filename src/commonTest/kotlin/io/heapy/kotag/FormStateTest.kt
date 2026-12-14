package io.heapy.kotag

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class FormStateTest {
    private fun HtmlParent.ids(selector: String) = querySelectorAll(selector).map { it["id"] }

    @Test
    fun radioGroupsAreScopedToTheWholeTreeAndFormOwner() {
        val root = HtmlParser.parse(
            """<!doctype html>
                <form id=f>
                  <input id=a name=g type=RADIO checked>
                  <input id=b name=G type=radio checked>
                  <input id=c type=radio checked><input id=d type=radio name='' checked>
                  <input id=e name=g type=radio checked form=missing>
                </form>
                <form id=h><input id=i name=g type=radio checked></form>
                <input id=j name=g type=radio checked form=f>
                <input id=k name=g type=radio checked>
                <input id=l name=g type=checkbox checked>
                <input id=m checked>
            """.trimIndent(),
        )
        assertEquals(listOf("b", "c", "d", "i", "j", "k", "l"), root.ids(":checked"))
        assertEquals(listOf("a", "b", "c", "d", "e", "i", "j", "k", "l"), root.ids(":default"))
        assertEquals(listOf("b", "c", "d"), root.getElementById("f")!!.ids(":checked"))
        assertFalse(root.getElementById("a")!!.matches(":checked"))
        assertTrue(root.getElementById("j")!!.matches(":checked"))
        assertEquals(emptyList(), root.ids(":indeterminate"))
    }

    @Test
    fun formReferencesHonorFirstIdAndDisconnectedFragmentAncestry() {
        val html = "<div id=x></div><form id=x><input type=radio id=a name=r checked>" +
            "<input type=radio id=b form=x name=r checked></form><input type=radio id=c name=r checked>"
        assertEquals(listOf("a", "c"), HtmlParser.parse(html).ids(":checked"))
        assertEquals(listOf("b", "c"), HtmlParser.parseFragment(html).ids(":checked"))
        val earlier = HtmlParser.parse("<input type=radio form=f name=t checked id=e>" +
            "<form id=f><input id=w type=radio name=t checked><input id=z type=radio form='' name=t checked>")
        assertEquals(listOf("w", "z"), earlier.ids(":checked"))
    }

    @Test
    fun indeterminateRadiosAndProgress() {
        val root = HtmlParser.parseFragment(
            "<progress id=a></progress><progress value=0></progress>" +
                "<input id=b type=radio><input id=c type=radio name=t><input id=d type=radio name=t>" +
                "<input type=radio name=u><input type=radio name=u checked><input type=checkbox>",
        )
        assertEquals(listOf("a", "b", "c", "d"), root.ids(":indeterminate"))
    }

    @Test
    fun selectedContentSkipsDatalistAndFindsWrappedOptions() {
        val root = HtmlParser.parseFragment(
            "<select><button><selectedcontent></selectedcontent></button>" +
                "<datalist><option id=hint>Hint</option></datalist>" +
                "<optgroup disabled><div><option id=locked>No</option></div></optgroup>" +
                "<div><option id=available><b>Yes</b></option></div></select>",
        )
        assertEquals(listOf("available"), root.ids(":checked"))
        assertEquals(listOf("locked"), root.ids("option:disabled"))
        assertEquals("<b>Yes</b>", root.querySelector("selectedcontent")!!.innerHtml())
    }

    @Test
    fun submitButtonsAndSelectedAttributesAreDefaults() {
        val page = HtmlParser.parse(
            """<input type=image id=i form=a><form id=a><button>other</button></form>
                <form><button type=button>click</button><button type=reset>reset</button>
                <button commandfor=reset>command</button><button id=b>submit</button></form>
                <form><select><button>Select</button><option selected id=one>One<option selected id=two>Two</select>
                <input type=SUBMIT id=s></form>
                <button type=submit>no owner</button><form><button id=x type=submit command=test>X</button></form>""",
        )
        assertEquals(listOf("i", "b", "one", "two", "s", "x"), page.ids(":default"))
        assertEquals(listOf("two"), page.ids(":checked"))
    }

    @Test
    fun requiredOnlyAppliesToRelevantControlTypes() {
        val root = HtmlParser.parseFragment(
            "<input id=a required><input type=invalid id=b><input id=c type=radio required>" +
                "<input id=h type=hidden required><input id=x type=color><input id=y type=range required><button id=z required></button>" +
                "<select id=d></select><textarea id=e required></textarea><p required>",
        )
        assertEquals(listOf("a", "c", "e"), root.ids(":required"))
        assertEquals(listOf("b", "h", "x", "y", "z", "d"), root.ids(":optional"))
    }
}
