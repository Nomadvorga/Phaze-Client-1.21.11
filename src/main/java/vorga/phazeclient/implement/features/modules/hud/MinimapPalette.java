package vorga.phazeclient.implement.features.modules.hud;

import net.minecraft.entity.EntityType;

/** Small symbols use contrasting pairs based on familiar creature colours. */
enum MinimapPalette {
    LEAF(0x72D75B, 0x163922), MOSS(0x779F56, 0x354470), BONE(0xE6E3D8, 0x555469),
    INK(0x282237, 0xC481EA), COAL(0x484044, 0xEF6267), SILK(0xFFF7E2, 0xAA837C),
    ROSE(0xFFA0A2, 0x883C54), COCOA(0x855336, 0xEACCAA), AMBER(0xFFCF4B, 0x683E22),
    EMBER(0xFF7844, 0x67212E), AQUA(0x64D8CA, 0x22577B), ICE(0xD4ECF5, 0x627393),
    OCEAN(0x5887B8, 0x17325F), MINT(0x8AED97, 0x36794D), COPPER(0xE58B57, 0x654133),
    LILAC(0xBB8ED5, 0x59305F), ASH(0xA7A4A0, 0x424051), BRICK(0xD55750, 0x51262A),
    HOSTILE(0xFF7561, 0x612334), NEUTRAL(0xF5E9AF, 0x564834);

    final int fill, edge;

    MinimapPalette(int fill, int edge) {
        this.fill = fill;
        this.edge = edge;
    }

    static MinimapPalette forMob(EntityType<?> type) {
        return switch (EntityType.getId(type).getPath()) {
            case "creeper", "turtle", "parrot" -> LEAF;
            case "zombie", "zombie_villager", "zombie_horse", "bogged" -> MOSS;
            case "skeleton", "skeleton_horse", "iron_golem" -> BONE;
            case "enderman", "endermite", "ender_dragon", "wither", "wither_skeleton" -> INK;
            case "spider", "cave_spider", "warden" -> COAL;
            case "sheep", "chicken", "ghast", "panda", "snow_golem" -> SILK;
            case "pig", "piglin", "zombified_piglin", "axolotl", "strider" -> ROSE;
            case "cow", "horse", "villager", "donkey", "mule", "bat", "rabbit", "hoglin" -> COCOA;
            case "bee", "ocelot", "camel", "blaze", "pufferfish" -> AMBER;
            case "magma_cube", "fox", "tropical_fish", "creaking" -> EMBER;
            case "allay", "glow_squid", "drowned", "guardian", "breeze" -> AQUA;
            case "stray", "polar_bear", "happy_ghast", "dolphin", "vex" -> ICE;
            case "squid", "phantom", "wandering_trader" -> OCEAN;
            case "slime", "frog" -> MINT;
            case "copper_golem", "armadillo", "husk", "cat" -> COPPER;
            case "witch", "shulker" -> LILAC;
            case "wolf", "pillager", "ravager", "evoker", "vindicator", "silverfish" -> ASH;
            case "mooshroom", "salmon", "sniffer" -> BRICK;
            default -> switch (type.getSpawnGroup()) {
                case MONSTER -> HOSTILE;
                case WATER_CREATURE, WATER_AMBIENT, UNDERGROUND_WATER_CREATURE -> AQUA;
                default -> NEUTRAL;
            };
        };
    }
}
