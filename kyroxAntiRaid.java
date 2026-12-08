package com.kyrox.antiraid;

import org.bukkit.*;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.BlockRedstoneEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;

public class KyroxAntiRaid extends JavaPlugin implements Listener, CommandExecutor {

    record Machine(String type, Location loc, long time) {}

    static class Menu implements InventoryHolder {
        public Inventory getInventory() { return null; }
    }

    private static final String TITLE = ChatColor.GREEN + "KYROX SMP "
            + ChatColor.GRAY + "Anti-Raid System " + ChatColor.YELLOW + "\u26A0";
    private static final int CLOCK_LIMIT = 40; // toggles per second

    private final List<Machine> machines = new ArrayList<>();
    private final Set<String> frozen = new HashSet<>();
    private final Map<Location, long[]> clocks = new HashMap<>();
    private final Map<UUID, Long> lastBroadcast = new HashMap<>();
    private boolean lavaAlerts = true, cmdMonitor = true;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        getCommand("antiraid").setExecutor(this);
        Bukkit.getScheduler().runTaskTimer(this, clocks::clear, 600L, 600L);
    }

    // ---------- helpers ----------
    private String key(Location l) {
        return l.getWorld().getName() + ":" + (l.getBlockX() >> 4) + ":" + (l.getBlockZ() >> 4);
    }

    private String ago(long t) {
        long s = (System.currentTimeMillis() - t) / 1000;
        if (s < 60) return s + "s ago";
        if (s < 3600) return (s / 60) + "m ago";
        return (s / 3600) + "h ago";
    }

    private void alert(String msg) {
        String m = ChatColor.DARK_RED + "[AntiRaid] " + ChatColor.YELLOW + msg;
        Bukkit.getConsoleSender().sendMessage(m);
        for (Player p : Bukkit.getOnlinePlayers())
            if (p.hasPermission("kyrox.antiraid")) p.sendMessage(m);
    }

    private ItemStack item(Material mat, String name, String... lore) {
        ItemStack it = new ItemStack(mat);
        ItemMeta meta = it.getItemMeta();
        meta.setDisplayName(name);
        meta.setLore(Arrays.asList(lore));
        it.setItemMeta(meta);
        return it;
    }

    private String onOff(boolean b) {
        return b ? ChatColor.GREEN + "ACTIVE" : ChatColor.RED + "OFF";
    }

    // ---------- menu ----------
    private void open(Player p) {
        Inventory inv = Bukkit.createInventory(new Menu(), 36, TITLE);
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ");
        for (int i = 0; i < 36; i++) inv.setItem(i, pane);

        List<String> lore = new ArrayList<>();
        if (machines.isEmpty()) lore.add(ChatColor.GRAY + "No lag machines detected.");
        for (int i = 0; i < machines.size(); i++) {
            Machine m = machines.get(i);
            Location l = m.loc();
            lore.add(ChatColor.GREEN + "#" + (i + 1) + " " + m.type() + ChatColor.YELLOW
                    + " <" + l.getBlockX() + ", " + l.getBlockY() + ", " + l.getBlockZ() + "> "
                    + ChatColor.GREEN + l.getWorld().getName() + ChatColor.GRAY + " (" + ago(m.time()) + ")");
        }
        lore.add(ChatColor.GREEN + "Frozen chunks: " + ChatColor.YELLOW + frozen.size());
        inv.setItem(4, item(Material.CLOCK, ChatColor.YELLOW + "Lag Machines " + ChatColor.GRAY
                + "(detector ON)", lore.toArray(new String[0])));

        inv.setItem(10, item(Material.ENDER_PEARL, ChatColor.GREEN + "Teleport",
                ChatColor.GRAY + "Go to the newest lag machine"));
        inv.setItem(13, item(Material.PACKED_ICE, ChatColor.GREEN + "Unfreeze All",
                ChatColor.GRAY + "Release every frozen chunk"));
        inv.setItem(16, item(Material.BARRIER, ChatColor.GREEN + "Clear History",
                ChatColor.GRAY + "Wipe detected machines"));
        inv.setItem(19, item(Material.COMPASS, ChatColor.GREEN + "Refresh"));
        inv.setItem(22, item(Material.LAVA_BUCKET, ChatColor.GREEN + "Lava Alerts",
                ChatColor.GRAY + "Status: " + onOff(lavaAlerts), ChatColor.GRAY + "Click to toggle"));
        inv.setItem(25, item(Material.COMMAND_BLOCK, ChatColor.GREEN + "Command Monitor",
                ChatColor.GRAY + "Status: " + onOff(cmdMonitor), ChatColor.GRAY + "Click to toggle"));

        inv.setItem(31, item(Material.PAPER, ChatColor.GREEN + "Status",
                ChatColor.GRAY + "Anti-Lava: " + onOff(lavaAlerts),
                ChatColor.GRAY + "Anti-BC Spam: " + onOff(true),
                ChatColor.GRAY + "/lp Locked: " + ChatColor.GREEN + "CONSOLE ONLY"));
        p.openInventory(inv);
    }

    @Override
    public boolean onCommand(CommandSender s, Command c, String l, String[] a) {
        if (s instanceof Player p) open(p);
        else s.sendMessage("In-game only.");
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Menu)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p) || !p.hasPermission("kyrox.antiraid")) return;

        switch (e.getRawSlot()) {
            case 10 -> {
                if (machines.isEmpty()) p.sendMessage(ChatColor.RED + "Nothing to teleport to.");
                else p.teleport(machines.get(0).loc());
            }
            case 13 -> frozen.clear();
            case 16 -> { machines.clear(); frozen.clear(); }
            case 22 -> lavaAlerts = !lavaAlerts;
            case 25 -> cmdMonitor = !cmdMonitor;
            case 19 -> {}
            default -> { return; }
        }
        if (e.getRawSlot() == 10) return;
        open(p);
    }

    // ---------- lag machine detector ----------
    @EventHandler
    public void onRedstone(BlockRedstoneEvent e) {
        Location l = e.getBlock().getLocation();
        if (frozen.contains(key(l))) {
            e.setNewCurrent(e.getOldCurrent());
            return;
        }
        long now = System.currentTimeMillis();
        long[] d = clocks.computeIfAbsent(l, k -> new long[]{0, now});
        if (now - d[1] > 1000) { d[0] = 0; d[1] = now; }
        if (++d[0] > CLOCK_LIMIT) {
            clocks.remove(l);
            machines.add(0, new Machine("REDSTONE CLOCK", l, now));
            if (machines.size() > 10) machines.remove(10);
            frozen.add(key(l));
            alert("Redstone clock at " + l.getBlockX() + ", " + l.getBlockY() + ", "
                    + l.getBlockZ() + " in " + l.getWorld().getName() + ". Chunk frozen.");
        }
    }

    // ---------- lava ----------
    @EventHandler
    public void onLava(PlayerBucketEmptyEvent e) {
        if (!lavaAlerts || e.getBucket() != Material.LAVA_BUCKET) return;
        Player p = e.getPlayer();
        if (p.hasPermission("kyrox.bypass")) return;
        e.setCancelled(true);
        alert(p.getName() + " tried to place lava at " + e.getBlock().getX() + ", "
                + e.getBlock().getY() + ", " + e.getBlock().getZ());
    }

    // ---------- commands ----------
    @EventHandler
    public void onCmd(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String cmd = e.getMessage().toLowerCase().split(" ")[0];

        if (cmd.equals("/lp") || cmd.equals("/luckperms")) {
            e.setCancelled(true);
            p.sendMessage(ChatColor.RED + "/lp is locked to console only.");
            alert(p.getName() + " tried " + e.getMessage());
            return;
        }
        if (cmd.equals("/bc") || cmd.equals("/broadcast") || cmd.equals("/say")) {
            long now = System.currentTimeMillis();
            if (now - lastBroadcast.getOrDefault(p.getUniqueId(), 0L) < 10_000
                    && !p.hasPermission("kyrox.bypass")) {
                e.setCancelled(true);
                p.sendMessage(ChatColor.RED + "Slow down. Broadcast cooldown is 10s.");
                return;
            }
            lastBroadcast.put(p.getUniqueId(), now);
        }
        if (cmdMonitor && Set.of("/op", "/deop", "/gamemode", "/give", "/execute", "/fill")
                .contains(cmd) && !p.isOp()) {
            alert(p.getName() + " ran " + e.getMessage());
        }
    }
             }
