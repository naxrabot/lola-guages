package studio.mbrew.lolagauges;

/**
 * A complete look for the dashboard: background, dial artwork, lettering and colours. The
 * drawing itself lives in GaugeRenderer; a theme says which dial to draw and with what palette.
 */
public final class Theme {

    public static final int DIAL_NEON = 0;
    public static final int DIAL_FIRE = 1;
    public static final int DIAL_GRIT = 2;
    public static final int DIAL_TUNER = 3;
    public static final int DIAL_CAT = 4;
    public static final int DIAL_CANDY = 5;

    public static final int BG_PLAIN = 0;
    public static final int BG_EMBERS = 1;
    public static final int BG_GRIT = 2;
    public static final int BG_CARBON = 3;
    public static final int BG_PAWS = 4;
    public static final int BG_DOTS = 5;

    public final String name;
    public final String blurb;
    public final int dial;
    public final int background;
    public final int bgTop;
    public final int bgBottom;
    /** Main lettering colour on the background. */
    public final int text;
    /** Quieter lettering (units). */
    public final int dim;
    /** Unlit part of rings, segments and bars. */
    public final int track;
    /** The colour gauges get when this theme is applied. */
    public final int accent;
    public final int warn;
    public final String valueFont;
    public final int valueFontStyle;
    public final String labelFont;
    /** Slant for the big number (0 = upright). */
    public final float skew;
    /** Soft glow behind lit parts; only reads well on dark themes. */
    public final boolean glow;
    /** Needs redrawing continuously (flames, blinking, twinkling). */
    public final boolean animated;

    private Theme(String name, String blurb, int dial, int background, int bgTop, int bgBottom,
            int text, int dim, int track, int accent, int warn, String valueFont,
            int valueFontStyle, String labelFont, float skew, boolean glow, boolean animated) {
        this.name = name;
        this.blurb = blurb;
        this.dial = dial;
        this.background = background;
        this.bgTop = bgTop;
        this.bgBottom = bgBottom;
        this.text = text;
        this.dim = dim;
        this.track = track;
        this.accent = accent;
        this.warn = warn;
        this.valueFont = valueFont;
        this.valueFontStyle = valueFontStyle;
        this.labelFont = labelFont;
        this.skew = skew;
        this.glow = glow;
        this.animated = animated;
    }

    private static final int NORMAL = 0;
    private static final int BOLD = 1;

    public static final Theme[] ALL = {
            new Theme("Midnight", "Sleek neon rings on black",
                    DIAL_NEON, BG_PLAIN, 0xFF000000, 0xFF000000,
                    0xFFF2F4F7, 0xFF7D8794, 0xFF1F2226, 0xFFFF3B47, 0xFFFFB703,
                    "sans-serif-light", NORMAL, "sans-serif-medium", 0f, true, false),
            new Theme("Inferno", "Live flames that grow with the reading",
                    DIAL_FIRE, BG_EMBERS, 0xFF1A0705, 0xFF000000,
                    0xFFFFE9C7, 0xFFB8703C, 0xFF2E120B, 0xFFFF7A1A, 0xFFFFF3C2,
                    "sans-serif-condensed", BOLD, "sans-serif-condensed", -0.18f, true, true),
            new Theme("Asphalt", "Dark and gritty: worn steel, rivets, hazard paint",
                    DIAL_GRIT, BG_GRIT, 0xFF121314, 0xFF0A0A0B,
                    0xFFD8D2C4, 0xFF8C8778, 0xFF2B2D30, 0xFFF2B90C, 0xFFFF3B1F,
                    "monospace", BOLD, "monospace", 0f, false, false),
            new Theme("Tuner", "Classic white-face needle dials with chrome",
                    DIAL_TUNER, BG_CARBON, 0xFF0D0D10, 0xFF050506,
                    0xFFEDEDED, 0xFF9A9CA3, 0xFF2A2B30, 0xFFE0202A, 0xFFFFB703,
                    "sans-serif-condensed", BOLD, "sans-serif-condensed", -0.12f, false, false),
            new Theme("Neko", "Light and cute: every gauge is a blinking cat",
                    DIAL_CAT, BG_PAWS, 0xFFFFF4F7, 0xFFFFEAF1,
                    0xFF4A3B47, 0xFFB0708A, 0xFFF6C9D8, 0xFFFF7FA8, 0xFFFF3D6E,
                    "casual", BOLD, "casual", 0f, false, true),
            new Theme("Sakura", "Light and cute: candy stripes, hearts and sparkles",
                    DIAL_CANDY, BG_DOTS, 0xFFE8FBF4, 0xFFFFE8F1,
                    0xFF5B3A57, 0xFFA0688F, 0xFFF3C6D8, 0xFFFF8FB8, 0xFFFF3D6E,
                    "casual", BOLD, "casual", 0f, false, true),
    };

    public static Theme get(int index) {
        return ALL[index >= 0 && index < ALL.length ? index : 0];
    }

    public boolean isLight() {
        return dial == DIAL_CAT || dial == DIAL_CANDY;
    }

    /** A translucent version of the lettering colour, for edit-mode outlines. */
    public int overlay(int alpha) {
        return (text & 0x00FFFFFF) | (alpha << 24);
    }
}
