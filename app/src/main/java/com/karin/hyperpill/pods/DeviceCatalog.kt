package com.karin.hyperpill.pods

/**
 * Moondrop device catalogue ported from HyperDrop's `DeviceModels`.
 *
 * HyperPILL itself only speaks the GAIA v3 subset used by the Pill family, so the hook
 * gates still accept Pill devices only (see [isPillFamily]). The rest of the table is
 * kept here for two reasons:
 *
 *  1. Name resolution. Several Pill variants announce themselves under names that the
 *     eight-product table does not spell exactly ("MOONDROP PILLS", "ZZZ-ANGELS-OWS",
 *     "PANDAER Open Air Pill"), and the alias table resolves them without guessing.
 *  2. Groundwork. Adding GAIA support for another Moondrop model later needs the alias
 *     list and the artwork key, both of which are recorded here rather than rediscovered.
 *
 * [supportsNonPillDevices] is the single switch that decides whether those extra entries
 * take part in the hook gates. It stays false because claiming an unsupported device
 * would swallow its official app's control channel without replacing it.
 */
object DeviceCatalog {

    /**
     * Whether non-Pill entries may enter the hook gates.
     *
     * Do not flip this on until the corresponding GAIA command set is implemented:
     * `BluetoothUpstreamHeadsetHook` swallows `connect`/`getDeviceConfig`/`getCommonConfig`
     * for anything it claims, so claiming a device we cannot drive would break it.
     */
    const val supportsNonPillDevices: Boolean = false

    data class Entry(
        val name: String,
        val aliases: List<String>,
        /** Artwork key in HyperDrop's archive; not bundled here yet. */
        val imageKey: String,
        /** True for the open-fit Pill hardware family this module drives. */
        val pillFamily: Boolean = false
    )

    private fun pill(name: String, aliases: List<String>, imageKey: String) =
        Entry(name, aliases, imageKey, pillFamily = true)

    private fun other(name: String, aliases: List<String>, imageKey: String) =
        Entry(name, aliases, imageKey)

    /**
     * Pill family first, then the rest of the catalogue in HyperDrop's order.
     *
     * Aliases are matched after [normalize], so they are written the way the device
     * announces itself (spaces and punctuation stripped).
     */
    val all: List<Entry> = listOf(
        // ---- Pill family (driven by this module) ------------------------------------
        pill("MOONDROP Pill", listOf("moondrop pill", "pill"), "moondrop_pill"),
        pill("MOONDROP PILL", listOf("pill"), "moondrop_pill"),
        pill("MOONDROP PILLS", listOf("pills", "pill", "moondroppill"), "moondrop_pill"),
        pill("LAPLACE-OBA-Ⅱ", listOf("laplaceoba", "laplace", "oba"), "laplace_oba"),
        pill("PANDAER Open Air Pill", listOf("pandaeropenairpill", "openairpill"), "pandaer_open_air_pill"),
        pill("Pill Gotoh Hitori", listOf("pillgotohhitori", "gotoh", "hitori"), "pill_gotoh_hitori"),
        pill("Pill Ijichi Nijika", listOf("pillijichinijika", "ijichi", "nijika"), "pill_ijichi_nijika"),
        pill("Pill Kita Ikuyo", listOf("pillkitaikuyo", "kitaikuyo", "ikuyo"), "pill_kita_ikuyo"),
        pill("Pill Yamada Ryo", listOf("pillyamadaryo", "yamada", "ryo"), "pill_yamada_ryo"),
        // Same hardware family as Pill (its base model), reusing the Pill GAIA subset.
        pill("ZZZ-ANGELS-OWS", listOf("zzzangelsows", "angels"), "zzz_angels_ows"),

        // ---- Other Moondrop / collab models -----------------------------------------
        // Kept for future GAIA support; not claimed by any hook while
        // supportsNonPillDevices is false.
        other("MOONDROP PUDDING", listOf("pudding", "布丁"), "moondrop_pudding"),
        other("MOONDROP MIRAGE", listOf("mirage", "海市蜃楼"), "moondrop_mirage"),
        other("BIANCA:STIGMATA", listOf("biancastigmata", "bianca", "stigmata"), "bianca_stigmata"),
        other("H.I.D.E.404_Klukai", listOf("404klukai", "klukai"), "h_i_d_e_404_klukai"),
        other("Me 163 Komet MOCA", listOf("me163kometmoca", "komet"), "me_163_komet_moca"),
        other("MOONDROP Alice", listOf("alice"), "moondrop_alice"),
        other("MOONDROP Dots", listOf("moondropdots"), "moondrop_dots"),
        other("MOONDROP EDGE", listOf("edge"), "moondrop_edge"),
        other("MOONDROP EDGE 2", listOf("edge2", "edgeii"), "moondrop_edge_2"),
        other("Moondrop EVO 2", listOf("moondropevo2"), "moondrop_evo_2"),
        other("MOONDROP Golden Ages", listOf("goldenages"), "moondrop_golden_ages"),
        other("MOONDROP Golden Ages 2", listOf("goldenages2", "ga2", "goldenagesii"), "moondrop_golden_ages_2"),
        other("MOONDROP littlewhite", listOf("littlewhite"), "moondrop_littlewhite"),
        other("MOONDROP MM3A", listOf("moondropmm3a"), "moondrop_mm3a"),
        other("MOONDROP MACA", listOf("maca"), "moondrop_moca"),
        other("MOONDROP MOON TRAVEL", listOf("moontravel", "travel"), "moondrop_moon_travel"),
        other("MOONDROP NEKOCAKE", listOf("nekocake", "neko"), "moondrop_nekocake"),
        other("Moondrop Nekocake Acht Acht Limited", listOf("nekocakeachtacht", "nekocake"), "moondrop_nekocake_acht_acht_limited"),
        other("Moondrop Nekocake QBZ-191", listOf("nekocakeqbz191", "nekocake"), "moondrop_nekocake_qbz_191"),
        other("Moondrop PUNISHING;GRAY RAVEN IOS", listOf("punishinggrayraven", "punishing", "raven"), "moondrop_punishing_gray_raven"),
        other("PUNISHING:GRAY RAVEN", listOf("punishinggrayraven", "punishing", "raven"), "punishing_gray_raven"),
        other("MOONDROP Space Travel", listOf("spacetravel"), "moondrop_space_travel"),
        other("MOONDROP SPARKS", listOf("sparks"), "moondrop_sparks"),
        other("MOONDROP Sparxie", listOf("sparxie"), "moondrop_sparxie"),
        other("Moondrop SUSANOO TWS IOS", listOf("susanoo"), "moondrop_susanoo_tws"),
        other("SUSANOO TWS", listOf("susanoo"), "susanoo_tws"),
        other("MOONDROP The Garden", listOf("garden"), "moondrop_the_garden"),
        other("Moondrop U.C.T.S.", listOf("moondropucts", "moondropu.c.t.s."), "moondrop_u_c_t_s"),
        other("MOONDROP Ultrasonic", listOf("ultrasonic"), "moondrop_ultrasonic"),
        other("MOONDROP VOYAGER", listOf("voyager"), "moondrop_voyager"),
        other("MOONDROP x YASUNO KIYONO", listOf("yasunokiyono", "yasuno", "kiyono"), "moondrop_x_yasuno_kiyono"),
        other("Nicole Reeyn", listOf("nicolereeyn", "nicole", "reeyn"), "nicole_reeyn"),
        other("PANDAER Space Travel 2", listOf("pandaerspacetravel2"), "pandaer_space_travel_2"),
        other("Space Travel 2", listOf("spacetravel2", "st2"), "space_travel_2"),
        other("Space Travel 2 Ultra", listOf("spacetravel2ultra"), "space_travel_2_ultra"),
        other("Space Force", listOf("spaceforce"), "space_force"),
        other("Robin's Earphones", listOf("robins", "robin", "知更鸟"), "robin_s_earphones"),
    )

    /**
     * Strips the punctuation devices differ on ("MOONDROP PILL" vs "moondrop-pill").
     *
     * Dots matter: "Moondrop U.C.T.S." announces itself with them, and leaving them in
     * meant the entry could only ever be found by exact display name, never by alias.
     */
    fun normalize(name: String?): String =
        name.orEmpty().lowercase()
            .replace("-", "").replace("_", "").replace(" ", "")
            .replace(".", "").replace("\u00B7", "")

    /** Longest alias first, so "goldenages2" wins over "goldenages". */
    private val byAlias: List<Pair<String, Entry>> =
        all.flatMap { entry -> entry.aliases.map { normalize(it) to entry } }
            .sortedByDescending { it.first.length }

    /**
     * @return the catalogue entry whose alias appears in [name], restricted to entries
     *         the hooks may claim.
     */
    fun match(name: String?): Entry? {
        val n = normalize(name)
        if (n.isEmpty()) return null
        return byAlias.firstOrNull { (alias, entry) ->
            n.contains(alias) && (entry.pillFamily || supportsNonPillDevices)
        }?.second
    }

    /** True for the Pill hardware family this module actually drives. */
    fun isPillFamily(name: String?): Boolean = match(name)?.pillFamily == true

    /** Exact display-name match, used before the looser alias scan. */
    fun byDisplayName(name: String?): Entry? {
        if (name.isNullOrBlank()) return null
        return all.firstOrNull { it.name.equals(name, ignoreCase = true) }
    }
}
