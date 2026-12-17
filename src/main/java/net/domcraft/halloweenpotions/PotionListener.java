package net.domcraft.halloweenpotions;

import net.domcraft.halloweenpotions.EffectManager.Active;
import net.domcraft.halloweenpotions.PotionDefs.Def;
import net.domcraft.halloweenpotions.PotionDefs.Kind;
import net.domcraft.halloweenpotions.PotionDefs.TierDef;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetLivingEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.entity.PotionSplashEvent;
import org.bukkit.event.inventory.BrewEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

import java.util.List;

final class PotionListener implements Listener {

    private final HalloweenPotions plugin;

    PotionListener(HalloweenPotions plugin) {
        this.plugin = plugin;
    }

    private PotionDefs defs() { return plugin.defs(); }
    private EffectManager fx() { return plugin.effects(); }

    // ---- 醸造: 奇妙なポーションから作ったときは yield 本、強化・スプラッシュ化は入っていた本数のまま ----

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onBrew(BrewEvent e) {
        List<ItemStack> results = e.getResults();
        for (int i = 0; i < results.size() && i < 3; i++) {
            ItemStack res = results.get(i);
            Def def = defs().defOf(res);
            if (def == null) continue;
            ItemStack in = e.getContents().getItem(i);
            int n = defs().isAwkward(in) ? def.yield() : (in == null ? 1 : in.getAmount());
            res.setAmount(Math.max(1, Math.min(def.yield(), n)));
        }
    }

    // ---- 飲む・投げる ----

    // ---- この台では効かない薬（disabled-here）: 飲めない・投げられない。薬は減らない ----

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onConsumeDisabled(PlayerItemConsumeEvent e) {
        Def def = defs().defOf(e.getItem());
        if (def == null || !defs().disabledHere.contains(def.id())) return;
        e.setCancelled(true);
        e.getPlayer().sendActionBar(PotionDefs.text(defs().disabledMessage));
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onLaunchDisabled(com.destroystokyo.paper.event.player.PlayerLaunchProjectileEvent e) {
        Def def = defs().defOf(e.getItemStack());
        if (def == null || !defs().disabledHere.contains(def.id())) return;
        e.setShouldConsume(false);
        e.setCancelled(true);
        e.getPlayer().sendActionBar(PotionDefs.text(defs().disabledMessage));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent e) {
        Def def = defs().defOf(e.getItem());
        if (def == null || def.kind() == Kind.VANILLA) return;
        TierDef td = def.tiers().get(defs().tierOf(e.getItem()));
        if (td != null) fx().apply(e.getPlayer(), def, td, 1.0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSplash(PotionSplashEvent e) {
        ItemStack item = e.getPotion().getItem();
        Def def = defs().defOf(item);
        if (def == null) return;
        TierDef td = def.tiers().get(defs().tierOf(item));
        for (LivingEntity le : e.getAffectedEntities()) {
            if (!(le instanceof Player p)) {
                e.setIntensity(le, 0);
                continue;
            }
            double in = e.getIntensity(le);
            if (td != null && def.kind() != Kind.VANILLA && in > 0) fx().apply(p, def, td, in);
        }
    }

    // ---- 殴ったとき（隠れ薬が切れる・吸血・嘆き） ----

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        Player attacker = attackerOf(e.getDamager());
        if (attacker == null || !(e.getEntity() instanceof LivingEntity victim)) return;
        if (victim instanceof ArmorStand || victim.equals(attacker)) return;

        if (fx().get(attacker, Kind.HIDE) != null) fx().end(attacker, Kind.HIDE, "攻撃したので ");

        Active vamp = fx().get(attacker, Kind.VAMPIRE);
        if (vamp != null && !attacker.isDead()) {
            double dealt = Math.min(e.getFinalDamage(), victim.getHealth() + victim.getAbsorptionAmount());
            double rate = victim instanceof Player ? vamp.valuePlayer() : vamp.value();
            if (dealt > 0 && rate > 0) {
                AttributeInstance ai = attacker.getAttribute(Attribute.MAX_HEALTH);
                double max = ai == null ? attacker.getHealth() : ai.getValue();
                attacker.setHealth(Math.min(max, attacker.getHealth() + dealt * rate));
            }
        }

        Active grief = fx().get(attacker, Kind.GRIEF);
        if (grief != null) fx().mark(victim, grief.value(), defs().griefMarkSeconds);
    }

    private static Player attackerOf(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    // ---- 無敵（首なし騎士の不死薬。11-03） ----

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamageInvuln(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) return;
        if (fx().get(p, Kind.INVULN) != null) e.setCancelled(true);
    }

    // ---- 受けるダメージを減らす（大魔女の秘薬） ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        switch (e.getCause()) {
            case VOID, KILL, SUICIDE, WORLD_BORDER -> { return; }
            default -> { }
        }
        Active w = fx().get(p, Kind.WITCH);
        if (w != null) e.setDamage(e.getDamage() * (1 - w.value()));
    }

    // ---- mob に狙われない（霊魂の隠れ薬） ----

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTarget(EntityTargetLivingEntityEvent e) {
        if (e.getTarget() instanceof Player p && e.getEntity() instanceof Mob
                && fx().get(p, Kind.HIDE) != null) {
            e.setCancelled(true);
        }
    }

    // ---- 片付け ----

    @EventHandler
    public void onDeath(PlayerDeathEvent e) { fx().clear(e.getPlayer()); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { fx().clear(e.getPlayer()); }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) { fx().syncTags(e.getPlayer()); }
}
