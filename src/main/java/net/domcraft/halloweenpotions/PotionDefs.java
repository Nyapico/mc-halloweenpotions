package net.domcraft.halloweenpotions;

import net.Indyuce.mmoitems.MMOItems;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.potion.PotionType;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;

/** config.yml の potions を読み、アイテムを作る。 */
final class PotionDefs {

    enum Kind { VANILLA, HIDE, VAMPIRE, GRIEF, WITCH, INVULN }

    enum Tier {
        BASE("base", ""), LONG("long", "（延長）"), STRONG("strong", "（強化）");
        final String key;
        final String suffix;
        Tier(String key, String suffix) { this.key = key; this.suffix = suffix; }
        static Tier of(String s) {
            for (Tier t : values()) if (t.key.equalsIgnoreCase(s)) return t;
            return null;
        }
    }

    record TierDef(int seconds, double value, double valuePlayer, List<PotionEffect> effects) {}

    record Def(String id, String ingredient, String name, Color color, Kind kind, int yield,
               EnumMap<Tier, TierDef> tiers, boolean splash) {}

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    final NamespacedKey keyId;
    final NamespacedKey keyTier;
    final Map<String, Def> defs = new LinkedHashMap<>();
    int griefMarkSeconds = 5;
    /** この台では効かない薬（ID）。飲めない・投げられない（11-03。首なし騎士の不死薬は hwboss だけ） */
    final java.util.Set<String> disabledHere = new java.util.HashSet<>();
    String disabledMessage = "&cこの薬は大王の闘技場でしか効かない";

    PotionDefs(HalloweenPotions plugin) {
        keyId = new NamespacedKey(plugin, "id");
        keyTier = new NamespacedKey(plugin, "tier");
    }

    void load(FileConfiguration cfg, Logger log) {
        defs.clear();
        griefMarkSeconds = cfg.getInt("grief-mark-seconds", 5);
        disabledHere.clear();
        disabledHere.addAll(cfg.getStringList("disabled-here"));
        disabledMessage = cfg.getString("disabled-message", disabledMessage);
        ConfigurationSection root = cfg.getConfigurationSection("potions");
        if (root == null) return;
        for (String id : root.getKeys(false)) {
            ConfigurationSection s = root.getConfigurationSection(id);
            if (s == null) continue;
            Kind kind;
            try {
                kind = Kind.valueOf(s.getString("kind", "vanilla").toUpperCase());
            } catch (IllegalArgumentException e) {
                log.warning("potions." + id + ": kind が不正 " + s.getString("kind"));
                continue;
            }
            EnumMap<Tier, TierDef> tiers = new EnumMap<>(Tier.class);
            ConfigurationSection ts = s.getConfigurationSection("tiers");
            if (ts != null) {
                for (String tk : ts.getKeys(false)) {
                    Tier tier = Tier.of(tk);
                    ConfigurationSection t = ts.getConfigurationSection(tk);
                    if (tier == null || t == null) {
                        log.warning("potions." + id + ".tiers." + tk + ": 段の名前が不正");
                        continue;
                    }
                    List<PotionEffect> effects = new ArrayList<>();
                    for (String e : t.getStringList("effects")) {
                        PotionEffect pe = parseEffect(e);
                        if (pe == null) log.warning("potions." + id + ": 効果が読めない " + e);
                        else effects.add(pe);
                    }
                    tiers.put(tier, new TierDef(t.getInt("seconds", 0), t.getDouble("value", 0),
                            t.getDouble("value-player", t.getDouble("value", 0)), effects));
                }
            }
            if (!tiers.containsKey(Tier.BASE)) {
                log.warning("potions." + id + ": base の段が無いので読み飛ばす");
                continue;
            }
            Color color;
            try {
                color = Color.fromRGB(Integer.parseInt(s.getString("color", "#FFFFFF").replace("#", ""), 16));
            } catch (IllegalArgumentException e) {
                color = Color.WHITE;
            }
            defs.put(id, new Def(id, s.getString("ingredient", ""), s.getString("name", id), color, kind,
                    Math.max(1, s.getInt("yield", 1)), tiers, s.getBoolean("splash", true)));
        }
    }

    private static PotionEffect parseEffect(String s) {
        String[] a = s.split(":");
        if (a.length != 3) return null;
        PotionEffectType type = Registry.EFFECT.get(NamespacedKey.minecraft(a[0].trim().toLowerCase()));
        if (type == null) return null;
        try {
            int amp = Integer.parseInt(a[1].trim());
            int sec = Integer.parseInt(a[2].trim());
            return new PotionEffect(type, type.isInstant() ? 1 : sec * 20, amp);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ---- アイテム ----

    ItemStack create(Def def, Tier tier, boolean splash, int amount) {
        TierDef td = def.tiers().get(tier);
        ItemStack it = new ItemStack(splash ? Material.SPLASH_POTION : Material.POTION, Math.max(1, amount));
        PotionMeta meta = (PotionMeta) it.getItemMeta();
        meta.setColor(def.color());
        // 1 スロットで複数本できる薬は、その本数まで重ねられるようにする（醸造台の枠にもそのまま入る）
        if (def.yield() > 1) meta.setMaxStackSize(def.yield());
        if (def.kind() == Kind.VANILLA) {
            for (PotionEffect pe : td.effects()) meta.addCustomEffect(pe, true);
        } else {
            meta.addItemFlags(ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
        }
        meta.displayName(text((splash ? "&7スプラッシュ " : "") + def.name() + tier.suffix));
        List<Component> lore = new ArrayList<>();
        for (String line : describe(def, td)) lore.add(text(line));
        if (splash) lore.add(text("&8投げると周りのプレイヤーに効く"));
        lore.add(text("&8ハロウィンの薬"));
        meta.lore(lore);
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keyId, PersistentDataType.STRING, def.id());
        pdc.set(keyTier, PersistentDataType.STRING, tier.key);
        it.setItemMeta(meta);
        return it;
    }

    List<String> describe(Def def, TierDef td) {
        String t = duration(td.seconds());
        return switch (def.kind()) {
            case VANILLA -> List.of();
            case HIDE -> List.of("&7" + t + "、敵の mob に狙われない", "&7（攻撃すると切れる）");
            case VAMPIRE -> List.of("&7" + t + "、与えたダメージの &c" + pct(td.value()) + "%&7 を回復",
                    "&7（プレイヤー相手は &c" + pct(td.valuePlayer()) + "%&7）");
            case GRIEF -> List.of("&7" + t + "、殴った相手の回復量を &c" + pct(td.value()) + "%&7 減らす",
                    "&7（殴ってから " + griefMarkSeconds + "秒）");
            case WITCH -> List.of("&7" + t + "、受ける最終ダメージを &c" + pct(td.value()) + "%&7 減らす");
            case INVULN -> List.of("&7" + t + "、どんなダメージも受けない");
        };
    }

    static String duration(int sec) {
        if (sec < 60) return sec + "秒間";
        int m = sec / 60, s = sec % 60;
        return s == 0 ? m + "分間" : m + "分" + s + "秒間";
    }

    static int pct(double v) {
        return (int) Math.round(v * 100);
    }

    static Component text(String legacy) {
        return LEGACY.deserialize(legacy).decoration(TextDecoration.ITALIC, false);
    }

    // ---- 判定 ----

    Def defOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String id = it.getItemMeta().getPersistentDataContainer().get(keyId, PersistentDataType.STRING);
        return id == null ? null : defs.get(id);
    }

    Tier tierOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        String t = it.getItemMeta().getPersistentDataContainer().get(keyTier, PersistentDataType.STRING);
        return t == null ? null : Tier.of(t);
    }

    boolean isOurs(ItemStack it, String id, Tier tier, boolean splash) {
        if (it == null || it.getType() != (splash ? Material.SPLASH_POTION : Material.POTION)) return false;
        Def d = defOf(it);
        return d != null && d.id().equals(id) && tierOf(it) == tier;
    }

    boolean isAwkward(ItemStack it) {
        if (it == null || it.getType() != Material.POTION) return false;
        if (!(it.getItemMeta() instanceof PotionMeta meta)) return false;
        return meta.getBasePotionType() == PotionType.AWKWARD && defOf(it) == null;
    }

    static boolean isMmoMaterial(ItemStack it, String id) {
        if (it == null || it.getType().isAir()) return false;
        try {
            return "MATERIAL".equals(MMOItems.getTypeName(it)) && id.equals(MMOItems.getID(it));
        } catch (RuntimeException e) {
            return false;
        }
    }
}
