package com.timomcgrath.rtp

import com.palmergames.bukkit.towny.TownyAPI
import com.timomcgrath.rtp.plugin.PluginHookProvider
import fr.formiko.mc.biomeutils.NMSBiomeUtils
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import io.papermc.paper.registry.RegistryAccess
import io.papermc.paper.registry.RegistryKey
import net.kyori.adventure.sound.Sound
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.Registry
import org.bukkit.entity.Player
import org.bukkit.potion.PotionEffect
import java.util.*
import java.util.concurrent.TimeUnit
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.block.Biome;

object RTPHandler {
    val cooldowns = mutableSetOf<UUID>()
    val rtping = mutableSetOf<UUID>()
    val isOcean = Bukkit.getTag("biomes", NamespacedKey("minecraft", "is_ocean"), Biome::class.java)

    fun rtpNow(player: Player, useCooldown: Boolean = true) {
        if (useCooldown && player.gameMode != GameMode.CREATIVE && cooldowns.contains(player.uniqueId)) {
            Messaging.send(player, "cooldown")
            return
        }
        // RegistryAccess.registryAccess().getRegistry(RegistryKey.BIOME)
        player.scheduler.run(RTP.instance, {
            // for (i in 0 until Settings.maxRolls) {
                // 
                // val location = getRandomLocation(player.world)
                // if (PluginHookProvider.dispatchAll(location)) {
                //     player.teleportAsync(location).thenRun {
                //         if (useCooldown) applyCooldown(player.uniqueId)
                //         playTeleportEffects(player)
                //     }
                //     // return@run
                // }
            // }

            tpPlayerToRandomLocationOrRetry(player, useCooldown, Settings.maxRolls)

            // Messaging.send(player, "no-valid-location")
        }, null)
    }


    fun tpPlayerToRandomLocationOrRetry(player: Player, useCooldown: Boolean, triesLeft: Int) {
        if(triesLeft <= 0) {
            Messaging.send(player, "no-valid-location")
            return
        }
        RTP.instance.logger.info("tpPlayerToRandomLocationOrRetry: $triesLeft")
        val world = player.world
        val x: Int
        val z: Int

        val corner1 = Settings.corner1
        val corner2 = Settings.corner2
        val minHeight = world.minHeight

        if (corner1[0] == corner2[0] && corner1[1] == corner2[1]) {
            // default to worldborder bounds
            val border = world.worldBorder
            val size = border.size / 2

            x = (border.center.x - size + Math.random() * border.size).toInt()
            z = (border.center.z - size + Math.random() * border.size).toInt()
        } else {
            x = (corner1[0] + Math.random() * (corner2[0] - corner1[0])).toInt()
            z = (corner1[1] + Math.random() * (corner2[1] - corner1[1])).toInt()
        }

        Bukkit.getRegionScheduler().execute(RTP.instance, world, x/16, z/16, {
            RTP.instance.logger.info("In region scheduler")
            val chunk = world.getChunkAt(x shr 4, z shr 4).getChunkSnapshot(true, false, false)
            val localX = x and 0xF
            val localZ = z and 0xF

            val y = chunk.getHighestBlockYAt(localX, localZ)
            val location = Location(world, x.toDouble(), (y + 1).toDouble(), z.toDouble())
            // y over the min value & not in ocean & block is solid.
            if (y >= minHeight
                    && isOcean!!.isTagged(chunk.getBiome(x, y, z))
                    //&& !NMSBiomeUtils.matchTag(location, "minecraft:is_ocean")
                    && chunk.getBlockType(localX, y, localZ).isSolid) {
                if (PluginHookProvider.dispatchAll(location)) {
                    player.teleportAsync(location).thenRun {
                        if (useCooldown) applyCooldown(player.uniqueId)
                        playTeleportEffects(player)
                    }
                    RTP.instance.logger.info("player teleported to $location")
                    return@execute
                }
            } else {
                RTP.instance.logger.info("Rerun tpPlayerToRandomLocationOrRetry location was invalid: $location")
                tpPlayerToRandomLocationOrRetry(player, useCooldown, triesLeft - 1)
                return@execute
            }
        });
    }

    fun rtp(player: Player) {
        rtp(player, false)
    }

    fun rtp(player: Player, ignoreMove: Boolean) {
        if (rtping.contains(player.uniqueId)) {
            Messaging.send(player, "already-teleporting")
            return
        }

        rtping.add(player.uniqueId)

        var cancelOnMove: ScheduledTask? = null
        if (Settings.cancelOnMove && !ignoreMove) cancelOnMove = cancelOnMove(player.uniqueId, player.location)

        Bukkit.getAsyncScheduler().runDelayed(RTP.instance, {
            cancelOnMove?.cancel()
            if (!rtping.contains(player.uniqueId)) {
                return@runDelayed
            }

            rtping.remove(player.uniqueId)

            rtpNow(player)
        }, Settings.delay, TimeUnit.SECONDS)

        playPreRtpEffects(player)
    }

    fun rtpOnFirstJoin(player: Player) {
        if (Settings.rtpOnFirstJoin) {
            rtp(player, true)
        }
    }


    fun rtpOnRespawn(player: Player): Boolean {
        if (!Settings.rtpOnRespawn) {
            return false
        }

        if (Bukkit.getPluginManager().isPluginEnabled("Towny")) {
            return TownyAPI.getInstance().getTown(player) == null
        }

        return true
    }

    fun getRandomLocation(world: World): Location {
        val corner1 = Settings.corner1
        val corner2 = Settings.corner2
        val minHeight = world.minHeight

        for (i in 0 until Settings.maxRolls) {
            val x: Int
            val z: Int

            if (corner1[0] == corner2[0] && corner1[1] == corner2[1]) {
                // default to worldborder bounds
                val border = world.worldBorder
                val size = border.size / 2

                x = (border.center.x - size + Math.random() * border.size).toInt()
                z = (border.center.z - size + Math.random() * border.size).toInt()
            } else {
                x = (corner1[0] + Math.random() * (corner2[0] - corner1[0])).toInt()
                z = (corner1[1] + Math.random() * (corner2[1] - corner1[1])).toInt()
            }

            val chunk = world.getChunkAt(x shr 4, z shr 4).getChunkSnapshot(true, false, false)
                // .thenApply { it.getChunkSnapshot(true, false, false) }.join()
            val localX = x and 0xF
            val localZ = z and 0xF
            val y = chunk.getHighestBlockYAt(localX, localZ)
            if (y < minHeight) continue
            val location = Location(world, x.toDouble(), (y + 1).toDouble(), z.toDouble())

        //    if (!NMSBiomeUtils.matchTag(location, "minecraft:is_ocean") && chunk.getBlockType(localX, y, localZ).isSolid) {
            // if (chunk.getBlockType(localX, y, localZ).isSolid) {
                return location
            // }
        }

        val x: Int
        val z: Int

        if (corner1[0] == corner2[0] && corner1[1] == corner2[1]) {
            // default to worldborder bounds
            val border = world.worldBorder
            val size = border.size / 2

            x = (border.center.x - size + Math.random() * border.size).toInt()
            z = (border.center.z - size + Math.random() * border.size).toInt()
        } else {
            x = (corner1[0] + Math.random() * (corner2[0] - corner1[0])).toInt()
            z = (corner1[1] + Math.random() * (corner2[1] - corner1[1])).toInt()
        }

        val chunk = world.getChunkAtAsync(x shr 4, z shr 4).thenApply { it.getChunkSnapshot(true, false, false) }.join()
        val localX = x and 0xF
        val localZ = z and 0xF
        val y = chunk.getHighestBlockYAt(localX, localZ)
        var adjustedY = y + 1
        if (y < minHeight) adjustedY = minHeight + 1
        return Location(world, x.toDouble(), adjustedY.toDouble(), z.toDouble())
    }

    fun playTeleportEffects(player: Player) {
        player.playSound(Sound.sound(org.bukkit.Sound.ENTITY_GENERIC_EXPLODE, Sound.Source.PLAYER, 1.0f, 1.0f))
        player.addPotionEffect(PotionEffect(org.bukkit.potion.PotionEffectType.BLINDNESS, 20, 1))
        Messaging.title(player, "teleported")
    }

    fun playPreRtpEffects(player: Player) {
        player.playSound(Sound.sound(org.bukkit.Sound.ENTITY_CREEPER_PRIMED, Sound.Source.PLAYER, 1.0f, 1.0f))
        Messaging.send(player, "teleporting")
    }

    fun applyCooldown(uuid: UUID) {
        cooldowns.add(uuid)
        Bukkit.getAsyncScheduler().runDelayed(RTP.instance, {
            cooldowns.remove(uuid)
        }, Settings.cooldown.toLong(), TimeUnit.MINUTES)
    }

    fun cancelRTP(uuid: UUID) {
        rtping.remove(uuid)
    }

    fun cancelOnMove(uuid: UUID, origin: Location): ScheduledTask {
        return Bukkit.getAsyncScheduler().runAtFixedRate(RTP.instance, {
            val player = Bukkit.getPlayer(uuid) ?: return@runAtFixedRate
            if (!rtping.contains(uuid)) {
                it.cancel()
                return@runAtFixedRate
            }

            if (player.location.distanceSquared(origin) > 1) {
                cancelRTP(uuid)
                Messaging.send(player, "cancelled")
                it.cancel()
            }
        }, 250, 250, TimeUnit.MILLISECONDS)
    }
}