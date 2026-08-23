package com.shiyuan.syextract.command;

import com.shiyuan.syextract.SyExtractPlugin;
import com.shiyuan.syextract.util.MessageUtil;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * 管理员红包管理命令 /syeop
 * 打开管理员红包管理面板，可删除未领完的红包
 */
public class SyOpCommand implements CommandExecutor {

    private final SyExtractPlugin plugin;

    public SyOpCommand(SyExtractPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(MessageUtil.getMessage("error.player-only"));
            return true;
        }

        if (!player.hasPermission("syextract.admin")) {
            player.sendMessage(MessageUtil.getMessage("error.no-permission"));
            return true;
        }

        // 打开管理员GUI
        plugin.getAdminGuiManager().openAdminGUI(player);
        return true;
    }
}
