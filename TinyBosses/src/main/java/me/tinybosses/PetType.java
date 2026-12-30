package me.tinybosses;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

public enum PetType {
    SKULL("skull", "Skull Sprite", Material.WITHER_SKELETON_SKULL, EntityType.WITHER, 0.25,
            "Your kills summon wolf allies"),
    WHISPER("whisper", "Deep Whisper", Material.SCULK_SHRIEKER, EntityType.WARDEN, 0.25,
            "Strength and sonic blasts on monsters"),
    BUBBLE("bubble", "Reef Bubble", Material.PRISMARINE_CRYSTALS, EntityType.ELDER_GUARDIAN, 0.3,
            "Water breathing and dolphin's grace"),
    TATER("tater", "Tater Tot", Material.POISONOUS_POTATO, null, 0.6,
            "Right-click a poisonous potato to feed it"),
    WYRM("wyrm", "Ember Wyrm", Material.DRAGON_HEAD, null, 0.7,
            "Elytra never wears out; sneak to boost");

    public final String id;
    public final String title;
    public final Material icon;
    public final EntityType body; // null = floating item model
    public final double scale;
    public final String ability;

    PetType(String id, String title, Material icon, EntityType body, double scale, String ability) {
        this.id = id;
        this.title = title;
        this.icon = icon;
        this.body = body;
        this.scale = scale;
        this.ability = ability;
    }

    public static PetType byId(String id) {
        for (PetType t : values()) if (t.id.equalsIgnoreCase(id)) return t;
        return null;
    }
}
