package ai.opencode.core.ui

/**
 * The OpenCode desktop palette (`packages/ui` theme `oc-2`, `--v2-*` tokens) for
 * [AppTheme.OpenCode]. In light mode a few colours are darkened just enough for WCAG AA (4.5:1) on
 * their fills; dark mode is the desktop's.
 */
internal object BrandPalette {
    private fun hex(value: String, alpha: Double = 1.0): ThemeRGBA {
        val v = value.removePrefix("#").toLong(16)
        return ThemeRGBA(((v shr 16) and 0xFF) / 255.0, ((v shr 8) and 0xFF) / 255.0, (v and 0xFF) / 255.0, alpha)
    }

    val opencode = ThemeDefinition(
        id = AppTheme.OpenCode,
        title = "OpenCode",
        light = ThemeVariant(
            canvas = hex("#FFFFFF"),
            canvasWeak = hex("#FAFAFA"),
            codeBand = hex("#FAFAFA"),
            userBubble = hex("#F2F2F2"),
            surfaceStrong = hex("#EEEEEE"),
            text = hex("#161616"),
            bodyText = hex("#242424"),
            textStrong = hex("#0A0A0A"),
            textWeak = hex("#5C5C5C"),
            textTertiary = hex("#6E6E6E"),
            border = hex("#E6E6E6"),
            borderStrong = hex("#CCCCCC"),
            accent = hex("#242424"),
            link = hex("#3A5BF6"),
            syntaxKeyword = hex("#C83B8A"),
            syntaxString = hex("#188540"),
            syntaxNumber = hex("#007B80"),
            syntaxComment = hex("#5C5C5C"),
            syntaxType = hex("#5230C2"),
            diffAddedFill = hex("#E7F9EA"),
            diffRemovedFill = hex("#FCECEB"),
            glassDiffAddedFill = hex("#198B43", 0.12),
            glassDiffRemovedFill = hex("#B82D35", 0.10),
            diffAddedText = hex("#17813E"),
            diffRemovedText = hex("#B82D35"),
            swatchCanvas = hex("#FFFFFF"),
            swatchRing = hex("#C7C7C7"),
            swatchAccent = hex("#242424"),
        ),
        dark = ThemeVariant(
            canvas = hex("#161616"),
            canvasWeak = hex("#101010"),
            codeBand = hex("#1C1C1C"),
            userBubble = hex("#2E2E2E"),
            surfaceStrong = hex("#3A3A3A"),
            text = hex("#EDEDED"),
            bodyText = hex("#DDDDDD"),
            textStrong = hex("#FAFAFA"),
            textWeak = hex("#AEAEAE"),
            textTertiary = hex("#8A8A8A"),
            border = hex("#2D2D2D"),
            borderStrong = hex("#454545"),
            accent = hex("#DBDBDB"),
            link = hex("#A2BCFF"),
            syntaxKeyword = hex("#F799C6"),
            syntaxString = hex("#96E3A6"),
            syntaxNumber = hex("#93E9F6"),
            syntaxComment = hex("#AEAEAE"),
            syntaxType = hex("#9E99F7"),
            diffAddedFill = hex("#14361D"),
            diffRemovedFill = hex("#461516"),
            glassDiffAddedFill = hex("#6BD586", 0.14),
            glassDiffRemovedFill = hex("#F17471", 0.14),
            diffAddedText = hex("#6BD586"),
            diffRemovedText = hex("#F17471"),
            swatchCanvas = hex("#161616"),
            swatchRing = hex("#454545"),
            swatchAccent = hex("#DBDBDB"),
        ),
    )

    /** The dark card colour islands surfaces use instead of [ThemeVariant.userBubble]. */
    internal val islandsDarkCardSurface = hex("#1B1C1F")

    /** The dark islands selection fill, paired with white onSelection (contrast 5.28:1). */
    internal val islandsDarkSelection = hex("#3562E0")

    val islands = ThemeDefinition(
        id = AppTheme.Islands,
        title = "Islands",
        light = ThemeVariant(
            canvas = hex("#FFFFFF"),
            canvasWeak = hex("#F7F7F7"),
            codeBand = hex("#F3F5F8"),
            userBubble = hex("#F3F5F8"),
            surfaceStrong = hex("#E8ECF2"),
            text = hex("#17191C"),
            bodyText = hex("#1F2329"),
            textStrong = hex("#0B0D10"),
            textWeak = hex("#5C6470"),
            textTertiary = hex("#858C96"),
            border = hex("#DDE2E9"),
            borderStrong = hex("#C4CBD5"),
            accent = hex("#2E5BDB"),
            link = hex("#2E5BDB"),
            syntaxKeyword = hex("#C83B8A"),
            syntaxString = hex("#187F3E"),
            syntaxNumber = hex("#007B80"),
            syntaxComment = hex("#5C6470"),
            syntaxType = hex("#5230C2"),
            diffAddedFill = hex("#E7F9EA"),
            diffRemovedFill = hex("#FCECEB"),
            glassDiffAddedFill = hex("#147A3A", 0.12),
            glassDiffRemovedFill = hex("#B82D35", 0.10),
            diffAddedText = hex("#147A3A"),
            diffRemovedText = hex("#B82D35"),
            swatchCanvas = hex("#FFFFFF"),
            swatchRing = hex("#C7CCD5"),
            swatchAccent = hex("#2E5BDB"),
        ),
        dark = ThemeVariant(
            canvas = hex("#0F1012"),
            canvasWeak = hex("#0F1012"),
            codeBand = hex("#22252B"),
            userBubble = hex("#262A33"),
            surfaceStrong = hex("#333741"),
            text = hex("#EEEEF1"),
            bodyText = hex("#E2E4E9"),
            textStrong = hex("#FFFFFF"),
            textWeak = hex("#A0A3AD"),
            textTertiary = hex("#9499A6"),
            border = hex("#2E323B"),
            borderStrong = hex("#464B57"),
            accent = hex("#94B6FF"),
            link = hex("#7FA3FF"),
            syntaxKeyword = hex("#F799C6"),
            syntaxString = hex("#96E3A6"),
            syntaxNumber = hex("#93E9F6"),
            syntaxComment = hex("#A0A3AD"),
            syntaxType = hex("#9E99F7"),
            diffAddedFill = hex("#14361D"),
            diffRemovedFill = hex("#461516"),
            glassDiffAddedFill = hex("#6BD586", 0.14),
            glassDiffRemovedFill = hex("#F17471", 0.14),
            diffAddedText = hex("#6BD586"),
            diffRemovedText = hex("#F17471"),
            swatchCanvas = hex("#0F1012"),
            swatchRing = hex("#454A56"),
            swatchAccent = hex("#94B6FF"),
        ),
    )
}
