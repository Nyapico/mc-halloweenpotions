package net.domcraft.halloweenpotions;

import io.lumine.mythic.lib.api.event.skill.PlayerCastSkillEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * スキル封じ（11-03）。タグ hwk_seal が付いている間は MythicLib のスキル（MMOItems の武器・セット効果など）を使えない。
 * タグは hwboss の hw-kingdoom.sk が大王の大技「壁の陰」の間だけ付ける。MythicLib があるときだけ登録する
 */
final class SealListener implements Listener {

    static final String TAG = "hwk_seal";
    private final Map<UUID, Long> lastNotice = new HashMap<>();

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCast(PlayerCastSkillEvent e) {
        Player p = e.getPlayer();
        if (p == null || !p.getScoreboardTags().contains(TAG)) return;
        e.setCancelled(true);
        long now = System.currentTimeMillis();
        Long last = lastNotice.get(p.getUniqueId());
        if (last == null || now - last > 1000) {
            lastNotice.put(p.getUniqueId(), now);
            p.sendActionBar(PotionDefs.text("&c&l大王にスキルを封じられている！"));
            p.playSound(p.getLocation(), "minecraft:block.chain.place", 0.6f, 0.6f);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        e.getPlayer().removeScoreboardTag(TAG);
    }
}
