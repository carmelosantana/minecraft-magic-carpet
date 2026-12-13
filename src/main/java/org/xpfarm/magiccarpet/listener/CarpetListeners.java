/*
 * MagicCarpet - wires Bukkit events to CarpetManager: this is what makes jumping fly.
 * Copyright (C) 2026 Carmelo Santana
 *
 * This program is free software: you can redistribute it and/or modify it under the
 * terms of the GNU Affero General Public License as published by the Free Software
 * Foundation, either version 3 of the License, or (at your option) any later version.
 * See the LICENSE file at the project root for the full license text.
 */
package org.xpfarm.magiccarpet.listener;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Keyed;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDismountEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerInputEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.xpfarm.magiccarpet.config.MagicCarpetConfig;
import org.xpfarm.magiccarpet.flight.RiderClearance;
import org.xpfarm.magiccarpet.item.CarpetItem;
import org.xpfarm.magiccarpet.session.CarpetManager;

/**
 * The single {@link Listener} that turns raw Bukkit events into {@link CarpetManager} calls.
 * Every method here is Bukkit-runtime-only (needs a live {@link Player}/{@link Entity}/{@link
 * org.bukkit.inventory.Inventory}), so — per the brief — this class has no unit tests; see the
 * task report for the full "no unit tests, all Bukkit events" reasoning. The two pieces of logic
 * factored out into their own package-private helpers ({@link CombatGraceTracker} and the
 * WorldGuard link in {@link WorldGuardRegionQuery}) are exactly the parts of this task that
 * <em>are</em> separable from the Bukkit runtime, and both are unit-tested directly.
 *
 * <p><strong>Why no defensive {@code try/catch} wrapping, unlike {@code CarpetManager}.</strong>
 * {@code CarpetManager.tick()} wraps every per-player slice because an exception escaping a
 * Bukkit <em>repeating task</em> cancels that task forever, taking every rider down with it.
 * That risk does not apply here: Bukkit's own event dispatcher already isolates one listener
 * method's exception from every other listener and from the event's source (it is caught and
 * logged by Bukkit itself, not propagated). Every branch below is written to be correct by
 * construction instead — null/type guards ({@code instanceof} patterns, which are inherently
 * null-safe) placed before any field access that could otherwise throw — rather than caught
 * after the fact.
 */
public final class CarpetListeners implements Listener {

    private static final String USE_PERMISSION = "magiccarpet.use";
    private static final String CRAFT_PERMISSION = "magiccarpet.craft";

    private final CarpetManager carpetManager;
    private final CombatGraceTracker combatGrace = new CombatGraceTracker();
    private final JumpPressTracker jumpPresses = new JumpPressTracker();

    private volatile MagicCarpetConfig config;

    public CarpetListeners(CarpetManager carpetManager, MagicCarpetConfig config) {
        this.carpetManager = Objects.requireNonNull(carpetManager, "carpetManager");
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Replaces the live configuration this listener reads {@code combat.drop-on-damage} and
     * {@code combat.grace-ticks} from. {@code /carpet reload} (task 10) must call this alongside
     * {@code CarpetManager.applyConfig} — the two objects hold independent config references
     * (this class never reaches into {@code CarpetManager} for its own copy), so a reload that
     * only updated {@code CarpetManager} would leave this listener's combat behaviour stale
     * until restart, the same staleness risk task 3's report already flagged for {@code
     * FlightGuard}. Read fresh (never captured into a local at construction) on every event.
     */
    public void applyConfig(MagicCarpetConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /**
     * Deploy trigger: pressing jump while standing on the ground holding a carpet in either hand.
     *
     * <p><strong>Why {@code PlayerInputEvent} rather than {@code PlayerJumpEvent}.</strong> The
     * original trigger was Paper's {@code PlayerJumpEvent}, and Bedrock players could not fly at
     * all. That event is derived from player <em>movement</em> — it carries a from/to {@link
     * org.bukkit.Location} pair — and nothing establishes that Geyser's movement translation
     * produces the pattern Paper's jump detection looks for. {@code PlayerInputEvent} is backed by
     * {@code ServerboundPlayerInputPacket}, which Geyser fills in explicitly for every Bedrock
     * client (see {@link JumpPressTracker} for the exact call), so this trigger works for both
     * editions by construction instead of by hoping a heuristic carries over.
     *
     * <p>Two consequences of the swap, both handled here rather than left implicit:
     *
     * <ul>
     *   <li>{@code Input#isJump()} is a held state, not a press, so {@link JumpPressTracker}
     *       converts it to an edge. It is updated on <em>every</em> event, before any rejection,
     *       or the recorded state would go stale.
     *   <li>{@code PlayerJumpEvent} implied the player was leaving the ground; a jump keypress
     *       does not. Ground contact is now checked explicitly via {@link
     *       RiderClearance#isGrounded}, which keeps the documented "deploys from the ground"
     *       behaviour and stops a mid-air keypress from deploying.
     * </ul>
     *
     * <p>Checks are ordered cheapest-and-most-likely-to-reject first, since this fires on every
     * input change of every player on the server, not just carpet users: the press edge rejects
     * the overwhelming majority (WASD changes carry no jump transition) before any map lookup,
     * and the item inspection that touches meta/PDC is last.
     *
     * <p>Every rejection here is silent — no message is sent. A player jumping without holding a
     * permitted carpet is just an ordinary jump; sending "no permission" or "still on cooldown" on
     * literally every jump they take would be constant spam. {@link CarpetManager#deploy} still
     * sends its own denial messages (world/region/permission) for the cases that {@code do} reach
     * it, since those are the direct result of the player deliberately holding a carpet and
     * jumping to use it.
     */
    @EventHandler
    public void onPlayerInput(PlayerInputEvent event) {
        Player player = event.getPlayer();
        if (!jumpPresses.isPress(player.getUniqueId(), event.getInput().isJump())) {
            return;
        }
        if (carpetManager.hasActiveSession(player)) {
            return;
        }
        if (combatGrace.isActive(player.getUniqueId(), currentTick())) {
            return;
        }
        if (!player.hasPermission(USE_PERMISSION)) {
            return;
        }
        if (!RiderClearance.isGrounded(player)) {
            return;
        }
        if (CarpetItem.findHeldCarpet(player.getInventory()) == null) {
            return;
        }
        carpetManager.deploy(player);
    }

    /**
     * Cancels any dismount of an active rider that {@code CarpetManager} did not itself just
     * cause. Without this, a seated rider pressing sneak — which vanilla treats as "get off the
     * vehicle" for any mount — would be ejected mid-flight, even though sneak is supposed to
     * mean "descend, stay seated" (see {@code CarpetMotion}). {@link
     * CarpetManager#isTeardownInProgress} is the flag this manager sets around its own
     * mount/anchor removal so that <em>that</em> dismount passes through uncancelled instead of
     * being fought.
     *
     * <p>Relevance check first ({@code instanceof Player}, then the {@code hasActiveSession} map
     * lookup) before touching the teardown flag or the cancellation state, since ordinary
     * vehicle dismounts (horses, boats, minecarts) fire this event constantly across a whole
     * server and are irrelevant here.
     */
    @EventHandler
    public void onEntityDismount(EntityDismountEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (!carpetManager.hasActiveSession(player)) {
            return;
        }
        if (carpetManager.isTeardownInProgress(player)) {
            return; // Our own dismiss() call caused this; let it through.
        }
        if (event.isCancellable()) {
            event.setCancelled(true);
        }
    }

    /**
     * Drops a rider who takes damage, when {@code combat.drop-on-damage} says to, and starts
     * their {@code combat.grace-ticks} redeploy cooldown (see {@link CombatGraceTracker} and
     * {@link #onPlayerJump}). {@code MONITOR} priority with {@code ignoreCancelled = true}
     * deliberately runs after every other plugin's chance to cancel the damage — a rider should
     * only be dropped for damage that is actually going to apply, not damage another plugin
     * (e.g. a PvP-protection or invulnerability plugin) is about to veto.
     *
     * <p>Relevance check first: {@code instanceof Player} then the {@code hasActiveSession} map
     * lookup, both cheap, before reading config or touching the grace tracker — this event fires
     * for every point of damage to every entity on the server, most of which are not a carpet
     * rider at all.
     *
     * <p><strong>Suffocation is exempt.</strong> Dropping a rider who is inside a block leaves
     * them inside that block with no carpet to fly out on, so they keep suffocating — turning a
     * survivable graze into a death. That is exactly how the first reported carpet fatality
     * happened (field report, v0.1.0): a collision bug embedded the rider in a dirt wall and this
     * handler then dismissed them into it. The collision bug itself is fixed in {@code
     * SeatedFlightMode}; this exemption is the second layer, so that any future way of ending up
     * inside terrain is merely unpleasant rather than lethal. The setting is named {@code
     * combat.drop-on-damage} and suffocation is not combat.
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof Player player)) {
            return;
        }
        if (!carpetManager.hasActiveSession(player)) {
            return;
        }
        if (event.getCause() == EntityDamageEvent.DamageCause.SUFFOCATION) {
            return;
        }
        MagicCarpetConfig activeConfig = this.config;
        if (!activeConfig.combatDropOnDamage()) {
            return;
        }
        combatGrace.startGrace(player.getUniqueId(), currentTick(), activeConfig.combatGraceTicks());
        carpetManager.dismiss(player, CarpetManager.DismissCause.COMBAT);
    }

    /**
     * Cancels the landing damage of a rider the server took off their carpet mid-air (see
     * {@code CarpetManager.DismissCause#DISALLOWED}). Runs early so other plugins see the
     * cancellation; the cheap cause check comes first so ordinary damage costs nothing.
     */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onFallDamage(EntityDamageEvent event) {
        if (event.getCause() != EntityDamageEvent.DamageCause.FALL) {
            return;
        }
        if (event.getEntity() instanceof Player player && carpetManager.consumeFallProtection(player)) {
            event.setCancelled(true);
        }
    }

    /** Tears down flight and drops the persisted fuel tank on disconnect. */
    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        carpetManager.dismiss(player, CarpetManager.DismissCause.QUIT);
        carpetManager.clearFuelTank(player);
        carpetManager.clearFallProtection(player);
        combatGrace.clear(player.getUniqueId());
        jumpPresses.clear(player.getUniqueId());
    }

    /**
     * Tears down flight on death and routes the rug being carried through the death itself,
     * rather than through {@code CarpetManager}'s normal dismiss-time inventory write.
     *
     * <p>{@link CarpetManager#dismiss} deliberately does nothing with the held rug for {@link
     * CarpetManager.DismissCause#DEATH} (see {@code CarpetManager.returnRug}'s Javadoc) because
     * only this event exposes {@link PlayerDeathEvent#getKeepInventory()} and its own {@code
     * getDrops()} list — the two things needed to answer "does this rug survive the death or
     * land on the ground with everything else." {@link CarpetManager#peekHeldRug} is called
     * <strong>before</strong> {@link CarpetManager#dismiss}, since {@code dismiss} removes the
     * session that item is stored on: with {@code keepInventory} true, the player's inventory is
     * never touched by death at all, so the rug is written straight back to the off-hand; with
     * it false, the inventory is about to be cleared and its former contents spawned as drops —
     * adding the rug to {@code event.getDrops()} (computed from the pre-death inventory, which
     * never held the rug because {@code deploy} already removed it) drops it at the death
     * location exactly like the rest of the inventory, without ever writing to the inventory that
     * is seconds away from being wiped.
     */
    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player player = event.getEntity();
        if (!carpetManager.hasActiveSession(player)) {
            return;
        }
        ItemStack heldRug = carpetManager.peekHeldRug(player);
        EquipmentSlot rugSlot = carpetManager.peekHeldRugSlot(player);
        carpetManager.dismiss(player, CarpetManager.DismissCause.DEATH);
        if (heldRug == null || rugSlot == null) {
            return;
        }
        if (event.getKeepInventory()) {
            player.getInventory().setItem(rugSlot, heldRug);
        } else {
            event.getDrops().add(heldRug);
        }
    }

    /**
     * Dismisses any session whose mount, anchor, or visual entity is physically in a chunk that
     * is unloading.
     *
     * <p><strong>Exact identity check, not location coincidence.</strong> This fix-pass version
     * replaces an earlier revision that inferred which sessions were affected by comparing each
     * online rider's <em>own</em> current chunk coordinates against the unloading chunk — a
     * proxy that could both false-positive (a rider merely standing at those coordinates, not
     * actually the one whose mount is there) and false-negative (a rider whose mount had drifted
     * a tick behind their own position). {@link CarpetManager#activeSessionEntityOwners()} gives
     * an exact map from every session's tracked entity UUIDs (mount/anchor plus both visual
     * passengers) to the owning player's UUID; this method matches that map against {@link
     * Chunk#getEntities()} — the actual entities physically present in the unloading chunk — by
     * UUID, not by tag or coordinate proximity.
     *
     * <p><strong>Cheap in the overwhelming common case.</strong> This event fires constantly —
     * every chunk that falls outside every player's view distance unloads, the vast majority of
     * the time with nobody flying anywhere on the server. The lookup map is built once per event
     * (never once per session or per candidate entity) and doubles as the early-out: an empty
     * map (no active session at all) returns immediately, before {@link Chunk#getEntities()} is
     * ever called. When sessions do exist, matching is an O(1) {@code Map.get} per entity
     * actually in the chunk, scoped to that one chunk rather than a scan of every session or
     * every online player.
     *
     * <p>{@code DismissCause.ERROR} is used for this teardown cause: none of the eight existing
     * causes is a semantic match for "the world unloaded out from under this session," and this
     * task's brief authorizes only additive, read-only touches to {@code CarpetManager} — not a
     * ninth cause. {@code ERROR}'s own Javadoc — "an isolated bug affecting one rider, not the
     * plugin or server shutting down" — is the closest existing fit: an orphaned mid-flight
     * session from an unloaded chunk is exactly that kind of anomaly, not a normal end-of-flight
     * reason like landing, fuel, combat, a command, a quit, or a death.
     *
     * <p>{@link CarpetManager#dismiss} is idempotent and null-safe, so no redundant lookup is
     * needed to guard against a chunk containing more than one of a single session's entities
     * (e.g. the mount and both visual passengers all unload together, the common case): every
     * match after the first is simply a harmless no-op.
     */
    @EventHandler
    public void onChunkUnload(ChunkUnloadEvent event) {
        Map<UUID, UUID> entityOwners = carpetManager.activeSessionEntityOwners();
        if (entityOwners.isEmpty()) {
            return; // No active session anywhere; nothing this chunk could possibly contain.
        }
        Chunk chunk = event.getChunk();
        for (Entity entity : chunk.getEntities()) {
            UUID ownerId = entityOwners.get(entity.getUniqueId());
            if (ownerId == null) {
                continue;
            }
            Player rider = Bukkit.getPlayer(ownerId);
            if (rider != null) {
                carpetManager.dismiss(rider, CarpetManager.DismissCause.ERROR);
            }
        }
    }

    /**
     * Denies the carpet recipe's result to a crafter without {@code magiccarpet.craft}.
     *
     * <p>Fires for every crafting-grid change on the server, so the relevance check is the very
     * first thing: {@code instanceof Keyed} is inherently null-safe (covers {@code
     * PrepareItemCraftEvent#getRecipe()} returning {@code null}, which it does whenever the
     * current grid arrangement matches no recipe at all — the overwhelmingly common case while a
     * player is fiddling with a crafting grid) and also safely rejects any non-carpet recipe
     * without ever touching {@code getKey()}, so nothing here can throw for an unrelated or
     * absent recipe. Only once the key actually matches {@link CarpetItem#recipeKey()} does this
     * method touch the viewer's permission and, if it is missing, clear the result.
     */
    @EventHandler
    public void onPrepareItemCraft(PrepareItemCraftEvent event) {
        Recipe recipe = event.getRecipe();
        if (!(recipe instanceof Keyed keyedRecipe)) {
            return;
        }
        if (!CarpetItem.recipeKey().equals(keyedRecipe.getKey())) {
            return;
        }
        HumanEntity viewer = event.getView().getPlayer();
        if (viewer != null && !viewer.hasPermission(CRAFT_PERMISSION)) {
            event.getInventory().setResult(null);
        }
    }

    private static int currentTick() {
        return Bukkit.getServer().getCurrentTick();
    }
}
