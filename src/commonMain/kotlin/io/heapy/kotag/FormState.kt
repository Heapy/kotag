package io.heapy.kotag

// Static form state, computed only for selectors that need it. A subtree query still
// needs to consider controls elsewhere in the tree, including a later checked radio.
internal class FormState(private val root: HtmlParent) {
    private val selections = HashMap<HtmlElement, HtmlElement?>()
    private var ids: Map<String, HtmlElement>? = null
    private var radios: Map<Pair<HtmlElement?, String>, HtmlElement>? = null
    private var submitters: Set<HtmlElement>? = null

    fun selectedOption(select: HtmlElement): HtmlElement? {
        if (select !in selections) selections[select] = select.selectedOption(select.options())
        return selections[select]
    }

    private fun formOf(element: HtmlElement): HtmlElement? {
        val id = element.attributes["form"]
        if (id != null && root is HtmlDocument) {
            if (id.isEmpty()) return null
            val index = ids ?: buildMap<String, HtmlElement> {
                root.forEachDescendant { node ->
                    if (node is HtmlElement) node.attributes["id"]?.let { if (it !in this) put(it, node) }
                }
            }.also { ids = it }
            return index[id]?.takeIf { it.isHtml("form") }
        }
        var ancestor = element.parent
        while (ancestor is HtmlElement) {
            if (ancestor.isHtml("form")) return ancestor
            ancestor = ancestor.parent
        }
        return null
    }

    fun checkedRadio(input: HtmlElement): HtmlElement? {
        val name = input.attributes["name"]
        if (name.isNullOrEmpty()) return input.takeIf { "checked" in it.attributes }
        val checked = radios ?: buildMap<Pair<HtmlElement?, String>, HtmlElement> {
            root.forEachDescendant { node ->
                if (node is HtmlElement && node.isHtml("input") && "checked" in node.attributes &&
                    node.inputType == "radio"
                ) {
                    val key = node.attributes["name"]
                    if (!key.isNullOrEmpty()) put(formOf(node) to key, node)
                }
            }
        }.also { radios = it }
        return checked[formOf(input) to name]
    }

    fun isDefaultButton(button: HtmlElement): Boolean {
        val buttons = submitters ?: buildSet<HtmlElement> {
            val forms = HashSet<HtmlElement>()
            root.forEachDescendant { node ->
                if (node is HtmlElement && node.isSubmitButton()) {
                    val form = formOf(node)
                    if (form != null && forms.add(form)) add(node)
                }
            }
        }.also { submitters = it }
        return button in buttons
    }
}

private val HtmlElement.inputType: String? get() = attributes["type"]?.asciiLowercase()

private fun HtmlElement.isSubmitButton(): Boolean = when (htmlName) {
    "input" -> inputType == "submit" || inputType == "image"
    "button" -> when (inputType) {
        "submit" -> true
        "button", "reset" -> false
        else -> "command" !in attributes && "commandfor" !in attributes &&
            (parent as? HtmlElement)?.isHtml("select") != true
    }
    else -> false
}

internal fun HtmlElement.checkedState(context: QueryContext): Boolean = when (htmlName) {
    "input" -> "checked" in attributes && when (inputType) {
        "checkbox" -> true
        "radio" -> context.forms.checkedRadio(this) === this
        else -> false
    }
    "option" -> {
        val owner = ownerSelect()
        if (owner == null || "multiple" in owner.attributes) "selected" in attributes
        else context.forms.selectedOption(owner) === this
    }
    else -> false
}

internal fun HtmlElement.indeterminateState(context: QueryContext): Boolean = when (htmlName) {
    "progress" -> "value" !in attributes
    "input" -> inputType == "radio" && context.forms.checkedRadio(this) == null
    else -> false
}

internal fun HtmlElement.defaultState(context: QueryContext): Boolean = when {
    isHtml("option") -> "selected" in attributes
    isHtml("input") && (inputType == "checkbox" || inputType == "radio") -> "checked" in attributes
    isSubmitButton() -> context.forms.isDefaultButton(this)
    else -> false
}

private val nonRequired = setOf("hidden", "range", "color", "button", "submit", "reset", "image")

// Browsers and WPT required-optional-hidden.html include hidden inputs in :optional.
// Buttons and non-required input types remain optional even with a required attribute.
internal fun HtmlElement.requiredState(): Boolean? = when (htmlName) {
    "select", "textarea" -> "required" in attributes
    "input" -> "required" in attributes && inputType !in nonRequired
    "button" -> false
    else -> null
}
