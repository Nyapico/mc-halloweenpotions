package net.domcraft.halloweenpotions;

import net.domcraft.halloweenpotions.PotionDefs.Def;
import net.domcraft.halloweenpotions.PotionDefs.Kind;
import net.domcraft.halloweenpotions.PotionDefs.TierDef;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;

import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * 独自効果（hide / vampire / grief / witch）の持ち時間を管理する。
 * サーバー内のメモリだけに持つので、サーバーを移ると切れる。
 */
final class EffectManager {

    static final String TAG_PREFIX = "hwpot_";

    record Active(String defId, double value, double valuePlayer, long expire) {}

    /** 嘆きの呪いで殴られた相手。体力が増えた分を毎 tick 削る。 */
    static final class Mark {
        double pct;
        long expire;
        double lastHealth = -1;
        double lastMax = -1;
    }

    private final HalloweenPotions plugin;
    private final Map<UUID, EnumMap<Kind, Active>> actives = new HashMap<>();
    private final Map<UUID, Mark> marks = new HashMap<>();

    EffectManager(HalloweenPotions plugin) {
        this.plugin = plugin;
    }

    void start() {
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickSecond, 20L, 20L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickMarks, 1L, 1L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::tickHidden, 1L, 1L);
    }

    // ---- 付与・参照 ----

    void apply(Player p, Def def, TierDef td, double scale) {
        int sec = Math.max(1, (int) Math.round(td.seconds() * scale));
        long expire = System.currentTimeMillis() + sec * 1000L;
        EnumMap<Kind, Active> map = actives.computeIfAbsent(p.getUniqueId(), k -> new EnumMap<>(Kind.class));
        Active old = map.get(def.kind());
        if (old != null && old.expire() > System.currentTimeMillis()) {
            // バニラと同じく、強い方を残す。同じ強さなら長い方
            if (old.value() > td.value() || (old.value() == td.value() && old.expire() >= expire)) return;
        }
        map.put(def.kind(), new Active(def.id(), td.value(), td.valuePlayer(), expire));
        if (def.kind() == Kind.HIDE || def.kind() == Kind.WITCH || def.kind() == Kind.INVULN) syncTags(p);
        if (def.kind() == Kind.HIDE) dropTargets(p);
        p.sendMessage(PotionDefs.text(def.name() + "&7 が効いている（" + PotionDefs.duration(sec) + "）"));
    }

    Active get(Player p, Kind kind) {
        EnumMap<Kind, Active> map = actives.get(p.getUniqueId());
        if (map == null) return null;
        Active a = map.get(kind);
        return a != null && a.expire() > System.currentTimeMillis() ? a : null;
    }

    void end(Player p, Kind kind, String why) {
        EnumMap<Kind, Active> map = actives.get(p.getUniqueId());
        if (map == null) return;
        Active a = map.remove(kind);
        if (a == null) return;
        if (kind == Kind.HIDE || kind == Kind.WITCH || kind == Kind.INVULN) syncTags(p);
        notifyEnd(p, a, why);
    }

    void clear(Player p) {
        actives.remove(p.getUniqueId());
        marks.remove(p.getUniqueId());
        syncTags(p);
    }

    void clearAll() {
        for (Player p : Bukkit.getOnlinePlayers()) clear(p);
        actives.clear();
        marks.clear();
    }

    void mark(LivingEntity victim, double pct, int seconds) {
        Mark m = marks.computeIfAbsent(victim.getUniqueId(), k -> new Mark());
        m.pct = Math.max(m.expire > System.currentTimeMillis() ? m.pct : 0, pct);
        m.expire = System.currentTimeMillis() + seconds * 1000L;
    }

    // ---- 毎秒・毎 tick ----

    private void tickSecond() {
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, EnumMap<Kind, Active>>> it = actives.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, EnumMap<Kind, Active>> e = it.next();
            Player p = Bukkit.getPlayer(e.getKey());
            if (p == null) { it.remove(); continue; }
            boolean tagChanged = false;
            Iterator<Map.Entry<Kind, Active>> ai = e.getValue().entrySet().iterator();
            while (ai.hasNext()) {
                Map.Entry<Kind, Active> a = ai.next();
                // EnumMap の要素は remove() のあと中身が null になるので、先に控える（11-03 にタグが外れない不具合）
                Kind kind = a.getKey();
                Active act = a.getValue();
                if (act.expire() > now) continue;
                ai.remove();
                if (kind == Kind.HIDE || kind == Kind.WITCH || kind == Kind.INVULN) tagChanged = true;
                notifyEnd(p, act, null);
            }
            if (tagChanged) syncTags(p);
            if (e.getValue().isEmpty()) it.remove();
        }
    }

    private void tickMarks() {
        if (marks.isEmpty()) return;
        long now = System.currentTimeMillis();
        Iterator<Map.Entry<UUID, Mark>> it = marks.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Mark> e = it.next();
            Mark m = e.getValue();
            Entity en = Bukkit.getEntity(e.getKey());
            if (!(en instanceof LivingEntity le) || le.isDead() || !le.isValid() || now > m.expire) {
                it.remove();
                continue;
            }
            AttributeInstance ai = le.getAttribute(Attribute.MAX_HEALTH);
            double max = ai == null ? le.getHealth() : ai.getValue();
            double h = le.getHealth();
            // 最大体力が変わった tick（形態変化・人数による体力の設定など）は削らない
            if (m.lastHealth >= 0 && max == m.lastMax && h > m.lastHealth + 1e-9) {
                double nh = Math.min(max, m.lastHealth + (h - m.lastHealth) * (1 - m.pct));
                le.setHealth(nh);
                h = nh;
            }
            m.lastHealth = h;
            m.lastMax = max;
        }
    }

    /** 隠れ薬の人を狙っている mob を毎 tick 探し、ほかの人へ狙いを移す（MythicMobs は狙いの変更を通知しないことがある）。 */
    private void tickHidden() {
        if (actives.isEmpty()) return;
        for (Map.Entry<UUID, EnumMap<Kind, Active>> e : actives.entrySet()) {
            if (!e.getValue().containsKey(Kind.HIDE)) continue;
            Player p = Bukkit.getPlayer(e.getKey());
            if (p != null && get(p, Kind.HIDE) != null) dropTargets(p);
        }
    }

    // ---- 補助 ----

    private void dropTargets(Player p) {
        for (Entity en : p.getNearbyEntities(48, 24, 48)) {
            if (en instanceof Mob mob && p.equals(mob.getTarget())) mob.setTarget(nextTarget(mob));
        }
    }

    /** 隠れ薬の効いていない、いちばん近いプレイヤー（32 マス以内・サバイバルかアドベンチャー）。いなければ null。 */
    private Player nextTarget(Mob mob) {
        Player best = null;
        double bestD = 32 * 32;
        for (Player q : mob.getWorld().getPlayers()) {
            if (q.isDead() || get(q, Kind.HIDE) != null) continue;
            if (q.getGameMode() != GameMode.SURVIVAL && q.getGameMode() != GameMode.ADVENTURE) continue;
            double d = q.getLocation().distanceSquared(mob.getLocation());
            if (d < bestD) { bestD = d; best = q; }
        }
        return best;
    }

    /**
     * Skript 用の目印。大魔女の秘薬の間は hwpot_dr<百分率>（確定ダメージを減らす）、
     * 霊魂の隠れ薬の間は hwpot_hide（大王の掴み・鎖の相手に選ばない）。首なし騎士の不死薬の間は hwpot_inv（大王の確定ダメージ・即死も防ぐ）。
     */
    void syncTags(Player p) {
        for (String t : p.getScoreboardTags().toArray(new String[0])) {
            if (t.startsWith(TAG_PREFIX)) p.removeScoreboardTag(t);
        }
        Active w = get(p, Kind.WITCH);
        if (w != null) p.addScoreboardTag(TAG_PREFIX + "dr" + PotionDefs.pct(w.value()));
        if (get(p, Kind.HIDE) != null) p.addScoreboardTag(TAG_PREFIX + "hide");
        if (get(p, Kind.INVULN) != null) p.addScoreboardTag(TAG_PREFIX + "inv");
    }

    private void notifyEnd(Player p, Active a, String why) {
        Def def = plugin.defs().defs.get(a.defId());
        String name = def == null ? a.defId() : def.name();
        p.sendMessage(PotionDefs.text("&7" + (why == null ? "" : why) + name + "&7 の効果が切れた"));
    }
}
