package com.fahadali.onemusic.ui.listening

/** Where the lights of each time of day are, and their colours, by day and by night ([BriefGlow]). */
internal object BriefGlows {
    val MORNING = listOf(
        BriefGlow(723f, 714f, 311f, 283f, 0f, 0.5f, intArrayOf(0xFFFCC1C3.toInt(), 0x809BB3FF.toInt()), floatArrayOf(0.18f, 0.67f, -0.17f, -0.65f)),
        BriefGlow(198f, 784f, 306f, 250f, 0f, 0.2f, intArrayOf(0xFFEAD5D0.toInt())),
        BriefGlow(688f, 46f, 402f, 192f, 168f, 0.5f, intArrayOf(0xFFA3E8FF.toInt(), 0xFF84A9FF.toInt(), 0xFFC3DFFF.toInt()), floatArrayOf(0.3f, 0.53f, -0.01f, -0.75f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(204f, 419f, 326f, 212f, 165f, 0.3f, intArrayOf(0xFF80D9FF.toInt())),
        BriefGlow(105f, 136f, 257f, 212f, 0f, 0.5f, intArrayOf(0xFFDDF8FF.toInt())),
        BriefGlow(761f, 311f, 318f, 193f, 176f, 0.5f, intArrayOf(0xFF85D4FF.toInt(), 0xFFD8F3FF.toInt(), 0xFFB3D2FE.toInt()), floatArrayOf(0f, 1.06f, -0.23f, -0.62f), floatArrayOf(0f, 0.5f, 1f)),
    )
    val WEEKEND = listOf(
        BriefGlow(782f, 772f, 336f, 306f, 0f, 0.5f, intArrayOf(0xFFADFFF8.toInt(), 0xFFF2DBDD.toInt()), floatArrayOf(0.18f, 0.67f, -0.17f, -0.65f)),
        BriefGlow(215f, 849f, 332f, 271f, 0f, 0.2f, intArrayOf(0xFFD9F1EF.toInt())),
        BriefGlow(689f, 50f, 434f, 208f, 168f, 0.5f, intArrayOf(0xFFD2E8F3.toInt(), 0xFFD2E7F2.toInt(), 0xFFD2E8F3.toInt()), floatArrayOf(0.3f, 0.53f, -0.01f, -0.75f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(221f, 453f, 353f, 229f, 165f, 0.3f, intArrayOf(0xFFF1D1D5.toInt())),
        BriefGlow(114f, 147f, 278f, 229f, 0f, 0.5f, intArrayOf(0xFFDDF8FF.toInt())),
        BriefGlow(823f, 337f, 344f, 208f, 176f, 0.5f, intArrayOf(0xFFEAD6E7.toInt(), 0xFFF5CDD2.toInt(), 0xFFF0E1E1.toInt()), floatArrayOf(-0.05f, 1.08f, -0.37f, -0.78f), floatArrayOf(0f, 0.5f, 1f)),
    )
    val AFTERNOON = listOf(
        BriefGlow(723f, 714f, 311f, 283f, 0f, 0.5f, intArrayOf(0xFF8AD0B1.toInt(), 0xFFE5F4A5.toInt()), floatArrayOf(0.41f, 0.54f, -0.16f, -0.68f)),
        BriefGlow(198f, 784f, 306f, 250f, 0f, 0.3f, intArrayOf(0xFFD2EAAF.toInt())),
        BriefGlow(688f, 46f, 402f, 192f, 168f, 0.2f, intArrayOf(0xFFF3FF73.toInt(), 0xFF3AD69A.toInt(), 0xFF0DDED4.toInt()), floatArrayOf(0.3f, 0.53f, -0.05f, -0.75f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(204f, 419f, 326f, 212f, 165f, 0.8f, intArrayOf(0xFFC3E6C6.toInt())),
        BriefGlow(105f, 136f, 257f, 212f, 0f, 0.5f, intArrayOf(0xFFEEFFFC.toInt())),
        BriefGlow(744f, 323f, 346f, 193f, -180f, 0.6f, intArrayOf(0xFF9FECDF.toInt(), 0xFFE9F5C7.toInt(), 0xFFC6F0E7.toInt()), floatArrayOf(0.16f, 0.76f, -0.1f, -0.59f), floatArrayOf(0f, 0.5f, 1f)),
    )
    val EVENING = listOf(
        BriefGlow(723f, 714f, 311f, 283f, 0f, 0.4f, intArrayOf(0xFFA4A9FF.toInt(), 0xFFFFD8BD.toInt()), floatArrayOf(0.26f, 0.63f, -0.35f, -0.74f)),
        BriefGlow(198f, 784f, 306f, 250f, 0f, 0.2f, intArrayOf(0xFFFFDCC7.toInt())),
        BriefGlow(688f, 46f, 402f, 192f, 168f, 0.3f, intArrayOf(0xFFFFB5A9.toInt(), 0xFF9D89FF.toInt(), 0xFFFFACB6.toInt()), floatArrayOf(0.3f, 0.53f, -0.05f, -0.75f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(204f, 419f, 326f, 212f, 165f, 0.4f, intArrayOf(0xFFBCB6FF.toInt())),
        BriefGlow(105f, 136f, 257f, 212f, 0f, 0.3f, intArrayOf(0xFFFFF1E5.toInt())),
        BriefGlow(747f, 309f, 346f, 193f, 171f, 0.3f, intArrayOf(0xFFFFD2CA.toInt(), 0xFFFFF1D5.toInt(), 0xFFF6BBFB.toInt()), floatArrayOf(-0.04f, 0.59f, -0.22f, -0.96f), floatArrayOf(0.1f, 0.52f, 1f)),
    )
    val MORNING_NIGHT = listOf(
        BriefGlow(723f, 723f, 311f, 255f, -164f, 0.15f, intArrayOf(0xFF6A00FF.toInt(), 0x800022FF.toInt()), floatArrayOf(-0.23f, -0.93f, 0.09f, 0.67f)),
        BriefGlow(205f, 737f, 362f, 234f, 146f, 0.1f, intArrayOf(0xFF0062FF.toInt())),
        BriefGlow(702f, 72f, 403f, 219f, 170f, 0.15f, intArrayOf(0xFF00BFFF.toInt(), 0xFF004DFF.toInt(), 0xFF0059BE.toInt()), floatArrayOf(0.32f, 0.52f, -0.07f, -0.73f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(230f, 415f, 354f, 123f, 160f, 0.1f, intArrayOf(0xFF0088C3.toInt())),
        BriefGlow(105f, 158f, 257f, 158f, 0f, 0.14f, intArrayOf(0xFF00789A.toInt())),
        BriefGlow(771f, 344f, 318f, 160f, 174f, 0.1f, intArrayOf(0xFF007CBF.toInt(), 0xFF006A9B.toInt(), 0xFF003681.toInt()), floatArrayOf(-0.09f, 1.08f, -0.24f, -0.79f), floatArrayOf(0f, 0.5f, 1f)),
    )
    val AFTERNOON_NIGHT = listOf(
        BriefGlow(723f, 723f, 311f, 255f, -164f, 0.15f, intArrayOf(0x80096022.toInt(), 0xFF096022.toInt()), floatArrayOf(0.91f, 0.9f, -0.75f, -0.53f)),
        BriefGlow(205f, 737f, 362f, 234f, 146f, 0.1f, intArrayOf(0xFF005C52.toInt())),
        BriefGlow(702f, 72f, 403f, 219f, 170f, 0.13f, intArrayOf(0xFFBFD200.toInt(), 0xFF00B26E.toInt(), 0xFF00A39B.toInt()), floatArrayOf(0.32f, 0.52f, -0.12f, -0.71f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(230f, 415f, 354f, 123f, 160f, 0.1f, intArrayOf(0xFF00766A.toInt())),
        BriefGlow(105f, 158f, 257f, 158f, 0f, 0.14f, intArrayOf(0xFF008079.toInt())),
        BriefGlow(771f, 344f, 318f, 160f, 174f, 0.1f, intArrayOf(0xFF006E5B.toInt(), 0xFF00621A.toInt(), 0xFF005644.toInt()), floatArrayOf(-0.09f, 1.08f, -0.32f, -0.8f), floatArrayOf(0f, 0.5f, 1f)),
    )
    val EVENING_NIGHT = listOf(
        BriefGlow(731f, 711f, 311f, 255f, -164f, 0.05f, intArrayOf(0xFF91007E.toInt())),
        BriefGlow(205f, 737f, 362f, 234f, 146f, 0.05f, intArrayOf(0xFF5906C7.toInt())),
        BriefGlow(702f, 72f, 403f, 219f, 170f, 0.15f, intArrayOf(0xFFE600FF.toInt(), 0xFF2B00FF.toInt(), 0xFFB14AFF.toInt()), floatArrayOf(0.32f, 0.52f, -0.12f, -0.71f), floatArrayOf(0f, 0.46f, 1f)),
        BriefGlow(230f, 415f, 354f, 123f, 160f, 0.05f, intArrayOf(0xFF49008D.toInt())),
        BriefGlow(105f, 158f, 257f, 158f, 0f, 0.05f, intArrayOf(0xFF81007F.toInt())),
        BriefGlow(771f, 344f, 318f, 160f, 174f, 0.05f, intArrayOf(0xFF1E0097.toInt(), 0xFF9F007F.toInt(), 0xFF4B009B.toInt()), floatArrayOf(-0.05f, 0.59f, -0.2f, -1.07f), floatArrayOf(0.1f, 0.52f, 1f)),
    )
}
