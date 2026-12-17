package net.domcraft.halloweenpotions;

import io.papermc.paper.potion.PotionMix;
import net.domcraft.halloweenpotions.PotionDefs.Def;
import net.domcraft.halloweenpotions.PotionDefs.Tier;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.RecipeChoice;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** ハロウィン用ポーション（2026-11-03）。醸造台のレシピと独自効果。 */
public final class HalloweenPotions extends JavaPlugin implements TabCompleter {

    private PotionDefs defs;
    private EffectManager effects;
    private final List<NamespacedKey> mixKeys = new ArrayList<>();

    PotionDefs defs() { return defs; }
    EffectManager effects() { return effects; }

    @Override
    public void onEnable() {
        saveDefaultConfig();
        defs = new PotionDefs(this);
        defs.load(getConfig(), getLogger());
        effects = new EffectManager(this);
        effects.start();
        registerMixes();
        getServer().getPluginManager().registerEvents(new PotionListener(this), this);
        if (getServer().getPluginManager().getPlugin("MythicLib") != null) {
            getServer().getPluginManager().registerEvents(new SealListener(), this);
            getLogger().info("スキル封じ（タグ " + SealListener.TAG + "）を有効にした");
        }
        getCommand("hwpotion").setExecutor(this);
        getCommand("hwpotion").setTabCompleter(this);
        for (Player p : Bukkit.getOnlinePlayers()) effects.syncTags(p);
    }

    @Override
    public void onDisable() {
        unregisterMixes();
        if (effects != null) effects.clearAll();
    }

    // ---- 醸造台のレシピ ----

    private void registerMixes() {
        int n = 0;
        for (Def def : defs.defs.values()) {
            String id = def.id();
            add(id + "_base", defs.create(def, Tier.BASE, false, 1),
                    PotionMix.createPredicateChoice(defs::isAwkward),
                    PotionMix.createPredicateChoice(it -> PotionDefs.isMmoMaterial(it, def.ingredient())));
            n++;
            if (def.tiers().containsKey(Tier.LONG)) {
                add(id + "_long", defs.create(def, Tier.LONG, false, 1),
                        PotionMix.createPredicateChoice(it -> defs.isOurs(it, id, Tier.BASE, false)),
                        new RecipeChoice.MaterialChoice(Material.REDSTONE));
                n++;
            }
            if (def.tiers().containsKey(Tier.STRONG)) {
                add(id + "_strong", defs.create(def, Tier.STRONG, false, 1),
                        PotionMix.createPredicateChoice(it -> defs.isOurs(it, id, Tier.BASE, false)),
                        new RecipeChoice.MaterialChoice(Material.GLOWSTONE_DUST));
                n++;
            }
            for (Tier t : def.splash() ? def.tiers().keySet() : java.util.Set.<Tier>of()) {
                add(id + "_" + t.key + "_splash", defs.create(def, t, true, 1),
                        PotionMix.createPredicateChoice(it -> defs.isOurs(it, id, t, false)),
                        new RecipeChoice.MaterialChoice(Material.GUNPOWDER));
                n++;
            }
        }
        getLogger().info("醸造レシピを " + n + " 本登録した（ポーション " + defs.defs.size() + " 種）");
    }

    private void add(String key, ItemStack result, RecipeChoice input, RecipeChoice ingredient) {
        NamespacedKey k = new NamespacedKey(this, key);
        Bukkit.getPotionBrewer().addPotionMix(new PotionMix(k, result, input, ingredient));
        mixKeys.add(k);
    }

    private void unregisterMixes() {
        for (NamespacedKey k : mixKeys) Bukkit.getPotionBrewer().removePotionMix(k);
        mixKeys.clear();
    }

    // ---- /hwpotion ----

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String label, String[] a) {
        if (a.length == 0) return false;
        switch (a[0].toLowerCase()) {
            case "reload" -> {
                unregisterMixes();
                reloadConfig();
                defs.load(getConfig(), getLogger());
                registerMixes();
                s.sendMessage("HalloweenPotions: 読み直した（" + defs.defs.size() + " 種・レシピ " + mixKeys.size() + " 本）");
            }
            case "list" -> {
                for (Def d : defs.defs.values()) {
                    s.sendMessage(d.id() + " … " + d.ingredient() + " / " + d.kind() + " / 段 " + d.tiers().keySet()
                            + " / " + d.yield() + " 本");
                }
            }
            case "give" -> {
                if (a.length < 3) return false;
                Player p = Bukkit.getPlayerExact(a[1]);
                Def d = defs.defs.get(a[2]);
                Tier t = a.length > 3 ? Tier.of(a[3]) : Tier.BASE;
                boolean splash = a.length > 4 && a[4].equalsIgnoreCase("splash");
                int amount = 1;
                try {
                    if (a.length > 5) amount = Integer.parseInt(a[5]);
                } catch (NumberFormatException ignored) { }
                if (p == null || d == null || t == null || !d.tiers().containsKey(t)) {
                    s.sendMessage("HalloweenPotions: 名前・ID・段のどれかが違う");
                    return true;
                }
                for (int i = 0; i < Math.max(1, Math.min(64, amount)); i++) {
                    Map<Integer, ItemStack> left = p.getInventory().addItem(defs.create(d, t, splash, 1));
                    left.values().forEach(it -> p.getWorld().dropItem(p.getLocation(), it));
                }
                s.sendMessage("HalloweenPotions: " + p.getName() + " に " + d.id() + " " + t.key + (splash ? " splash" : "")
                        + " を " + amount + " 本");
            }
            default -> { return false; }
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String label, String[] a) {
        List<String> out = new ArrayList<>();
        switch (a.length) {
            case 1 -> out.addAll(List.of("give", "list", "reload"));
            case 2 -> { if (a[0].equalsIgnoreCase("give")) Bukkit.getOnlinePlayers().forEach(p -> out.add(p.getName())); }
            case 3 -> { if (a[0].equalsIgnoreCase("give")) out.addAll(defs.defs.keySet()); }
            case 4 -> { if (a[0].equalsIgnoreCase("give")) out.addAll(List.of("base", "long", "strong")); }
            case 5 -> { if (a[0].equalsIgnoreCase("give")) out.add("splash"); }
            default -> { }
        }
        String last = a.length == 0 ? "" : a[a.length - 1].toLowerCase();
        out.removeIf(x -> !x.toLowerCase().startsWith(last));
        return out;
    }
}
