package com.example.omnicore

enum class OmegaDomain(val label: String, val shortLabel: String) {
    VOICE_ACOUSTICS("1. Voice, Acoustics & Speech", "Voice"),
    VISION_SPATIAL("2. Live Vision, AR & Spatial", "Vision"),
    OS_AGENTICS("3. Autonomous OS & Gestures", "OS Agent"),
    COGNITIVE_BRAIN("4. Cognitive & Multi-Agent Brain", "Cognitive"),
    HYPER_MEMORY("5. Hyper-Memory & Digital Twin", "Memory"),
    COMMS_SOCIAL("6. Comms, Calls & Relationships", "Comms"),
    INST_QUANT("7. Institutional Trading & Quant", "Quant"),
    PERSONAL_WEALTH("8. Finance, Tax & Wealth", "Wealth"),
    DEVOPS_CODING("9. Coding, DevOps & Maker", "DevOps"),
    DEEP_RESEARCH("10. Research & Fact-Checking", "Research"),
    EXEC_OPS("11. Productivity & Executive Ops", "Ops"),
    CREATIVE_STUDIO("12. Creative Studio & Writing", "Creative"),
    LEARNING_MASTERY("13. Learning, Tutoring & Languages", "Learning"),
    SMART_HOME_IOT("14. Smart Home, IoT & Energy", "IoT"),
    AUTO_TRAVEL("15. Auto, Travel & Field Ops", "Travel"),
    HEALTH_LONGEVITY("16. Health, Biometrics & Longevity", "Health"),
    CYBER_SECURITY("17. Security, Privacy & Forensics", "Security"),
    HARDWARE_EDGE("18. Hardware Sensors & Edge AI", "Hardware"),
    FAMILY_LEGAL("19. Family, Home Ops & Legal", "Family"),
    ECOSYSTEM_SWARM("20. Ecosystem, Swarm & Evolution", "Swarm")
}

data class OmegaFeatureSpec(
    val id: Int,
    val title: String,
    val summary: String,
    val domain: OmegaDomain,
    val kind: OmniImplementationKind,
    val toolKey: String
)

object OmegaCatalog {
    val ALL: List<OmegaFeatureSpec> by lazy {
        (OmegaCatalogPart1.ITEMS + OmegaCatalogPart2.ITEMS).sortedBy { it.id }
    }

    const val TOTAL_COMBINED_COUNT: Int = 628

    fun byDomain(domain: OmegaDomain): List<OmegaFeatureSpec> = ALL.filter { it.domain == domain }

    fun search(query: String, domain: OmegaDomain? = null): List<OmegaFeatureSpec> {
        val q = query.trim().lowercase()
        return ALL.filter { spec ->
            (domain == null || spec.domain == domain) &&
                (q.isBlank() ||
                    spec.title.lowercase().contains(q) ||
                    spec.summary.lowercase().contains(q) ||
                    spec.toolKey.lowercase().contains(q) ||
                    "#${spec.id}" == q ||
                    spec.id.toString() == q)
        }
    }
}
