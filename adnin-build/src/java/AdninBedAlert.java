import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;

/** BedAlert script body from the supplied Forge instance, compiled against the v26 B4 API subset. */
final class AdninBedAlert extends AdninBedAlertApi {
    final long ARM_DELAY_MS = 3000L;
    final double INITIAL_IGNORE_RANGE_SQ = 100.0;
    final int HOME_SCAN_HORIZONTAL_RANGE = 20;
    final int HOME_SCAN_VERTICAL_RANGE = 8;
    final int HOME_SCAN_BLOCKS_PER_TICK = 512;
    final long HOME_SCAN_RETRY_DELAY_MS = 500L;

    final int[][] BED_HORIZONTAL_OFFSETS = {
        { 1, 0, 0 }, { -1, 0, 0 }, { 0, 0, 1 }, { 0, 0, -1 }
    };

    final List<Vec3> bedCandidateFirst = new ArrayList<Vec3>();
    final List<Vec3> bedCandidateSecond = new ArrayList<Vec3>();
    final List<Vec3> bedCandidateCenters = new ArrayList<Vec3>();
    final HashSet<String> bedCandidateKeys = new HashSet<String>();
    final HashSet<String> ignoredPlayerKeys = new HashSet<String>();
    final HashMap<String, Long> lastAlertTimes = new HashMap<String, Long>();

    boolean gameDetected = false;
    boolean ignoredPlayersMarked = false;
    boolean alertingArmed = false;
    boolean stoppedForDestroyedBed = false;
    boolean homeScanInProgress = false;
    boolean hadActiveTargets = false;
    boolean alertSentForCurrentWave = false;

    long gameStartedAt = 0L;
    long nextHomeScanAt = 0L;
    long lastErrorLogAt = 0L;

    Vec3 gameStartPosition = null;
    Vec3 homeBedFirst = null;
    Vec3 homeBedSecond = null;
    Vec3 homeBedCenter = null;

    int homeScanX = 0;
    int homeScanY = 0;
    int homeScanZ = 0;
    int homeScanMinY = 0;
    int homeScanMaxX = 0;
    int homeScanMaxY = 0;
    int homeScanMinZ = 0;
    int homeScanMaxZ = 0;

    void onLoad() {
        modules.registerDescription(
            "Alerts when an opposing player approaches the home bed."
        );
        modules.registerSlider("Alert range", " blocks", 30.0, 5.0, 100.0, 1.0);
        modules.registerSlider("Alert cooldown", " seconds", 3.0, 0.5, 30.0, 0.5);
    }

    void onEnable() {
        resetAllState();
    }

    void onDisable() {
        resetAllState();
    }

    void onWorldJoin(Entity entity) {
        if (entity != null && entity.isUser) resetAllState();
    }

    void onPreUpdate() {
        try {
            updateBedAlert();
        } catch (Exception error) {
            long now = client.time();
            if (now - lastErrorLogAt >= 5000L) {
                lastErrorLogAt = now;
                client.log("[BedAlert] Update error: " + error);
            }
        }
    }

    boolean onChat(String message, int type) {
        if (message == null) return true;
        String clean = stripText(message).trim();

        if (!gameDetected
            && clean.contains("Protect your bed and destroy the enemy beds")) {
            beginGame();
        }

        String lower = clean.toLowerCase();
        if (gameDetected && (lower.contains("your bed was destroyed")
            || lower.contains("your bed has been destroyed"))) {
            stopForDestroyedBed();
        }
        return true;
    }

    boolean onPacketReceived(SPacket packet) {
        if (gameDetected && alertingArmed && packet instanceof S23) {
            S23 blockChange = (S23) packet;
            if (blockChange.position != null
                && isHomeBedBlockPosition(blockChange.position)
                && !isBedBlock(blockChange.block)) {
                stopForDestroyedBed();
            }
        }
        return true;
    }

    void updateBedAlert() {
        boolean inGame = isBedwarsGameRunning();
        if (!inGame) {
            if (gameDetected) resetAllState();
            return;
        }

        if (!gameDetected) beginGame();
        if (stoppedForDestroyedBed) return;

        Entity localPlayer = client.getPlayer();
        if (localPlayer == null) return;
        List<Entity> players = world.getPlayerEntities();
        if (players == null) players = new ArrayList<Entity>();

        long now = client.time();
        if (homeBedCenter == null) {
            captureDirectBedCandidates();
            if (homeScanInProgress) processHomeBedScanBatch();
            if (!homeScanInProgress && bedCandidateCenters.isEmpty()
                && now >= nextHomeScanAt) {
                Vec3 scanCenter = gameStartPosition == null
                    ? localPlayer.getPosition() : gameStartPosition;
                beginHomeBedScan(scanCenter);
                if (homeScanInProgress) processHomeBedScanBatch();
            }
        }

        if (now - gameStartedAt < ARM_DELAY_MS) return;

        if (!ignoredPlayersMarked) {
            markInitiallyIgnoredPlayers(localPlayer, players);
            ignoredPlayersMarked = true;
        }

        if (homeBedCenter == null) selectNearestHomeBed(localPlayer.getPosition());
        if (homeBedCenter == null) return;

        alertingArmed = true;
        checkLoadedHomeBedState(localPlayer);
        if (stoppedForDestroyedBed) return;

        updateThreatAlerts(localPlayer, players, now);
    }

    void beginGame() {
        resetMatchData();
        gameDetected = true;
        gameStartedAt = client.time();

        Entity localPlayer = client.getPlayer();
        if (localPlayer != null) {
            gameStartPosition = localPlayer.getPosition();
            beginHomeBedScan(gameStartPosition);
        }
    }

    void resetAllState() {
        resetMatchData();
        gameDetected = false;
        gameStartedAt = 0L;
        lastErrorLogAt = 0L;
    }

    void resetMatchData() {
        bedCandidateFirst.clear();
        bedCandidateSecond.clear();
        bedCandidateCenters.clear();
        bedCandidateKeys.clear();
        ignoredPlayerKeys.clear();
        lastAlertTimes.clear();

        ignoredPlayersMarked = false;
        alertingArmed = false;
        stoppedForDestroyedBed = false;
        homeScanInProgress = false;
        hadActiveTargets = false;
        alertSentForCurrentWave = false;
        nextHomeScanAt = 0L;

        gameStartPosition = null;
        homeBedFirst = null;
        homeBedSecond = null;
        homeBedCenter = null;
    }

    void captureDirectBedCandidates() {
        addBedCandidate(modules.getBedAuraPosition());
        addBedCandidate(modules.getWhitelistedBedPos());

        List<TileEntity> tileEntities = world.getTileEntities();
        if (tileEntities == null) return;
        for (TileEntity tile : tileEntities) {
            if (tile == null) continue;
            addBedCandidate(tile.getPosition());
        }
    }

    void beginHomeBedScan(Vec3 position) {
        if (position == null) {
            nextHomeScanAt = client.time() + HOME_SCAN_RETRY_DELAY_MS;
            return;
        }

        Vec3 center = position.floor();
        int centerX = (int) center.x;
        int centerY = (int) center.y;
        int centerZ = (int) center.z;

        homeScanX = centerX - HOME_SCAN_HORIZONTAL_RANGE;
        homeScanY = Math.max(0, centerY - HOME_SCAN_VERTICAL_RANGE);
        homeScanZ = centerZ - HOME_SCAN_HORIZONTAL_RANGE;
        homeScanMinY = homeScanY;
        homeScanMaxX = centerX + HOME_SCAN_HORIZONTAL_RANGE;
        homeScanMaxY = Math.min(255, centerY + HOME_SCAN_VERTICAL_RANGE);
        homeScanMinZ = homeScanZ;
        homeScanMaxZ = centerZ + HOME_SCAN_HORIZONTAL_RANGE;
        homeScanInProgress = true;
    }

    void processHomeBedScanBatch() {
        int processed = 0;
        while (homeScanInProgress && processed < HOME_SCAN_BLOCKS_PER_TICK) {
            if (isBedBlock(world.getBlockAt(homeScanX, homeScanY, homeScanZ))) {
                addBedCandidate(new Vec3(homeScanX, homeScanY, homeScanZ));
            }
            processed++;

            homeScanY++;
            if (homeScanY > homeScanMaxY) {
                homeScanY = homeScanMinY;
                homeScanZ++;
                if (homeScanZ > homeScanMaxZ) {
                    homeScanZ = homeScanMinZ;
                    homeScanX++;
                    if (homeScanX > homeScanMaxX) {
                        homeScanInProgress = false;
                        nextHomeScanAt = client.time() + HOME_SCAN_RETRY_DELAY_MS;
                    }
                }
            }
        }
    }

    boolean addBedCandidate(Vec3 possibleBed) {
        if (possibleBed == null) return false;
        Vec3 bed = possibleBed.floor();
        if (!isBedBlock(world.getBlockAt(bed))) return false;

        Vec3 partner = findBedPartner(bed);
        if (partner == null) return false;

        String firstKey = blockKey(bed);
        String secondKey = blockKey(partner);
        String pairKey = firstKey.compareTo(secondKey) <= 0
            ? firstKey + "|" + secondKey
            : secondKey + "|" + firstKey;
        if (!bedCandidateKeys.add(pairKey)) return true;

        Vec3 center = new Vec3(
            (bed.x + partner.x) * 0.5 + 0.5,
            (bed.y + partner.y) * 0.5 + 0.5,
            (bed.z + partner.z) * 0.5 + 0.5
        );
        bedCandidateFirst.add(bed);
        bedCandidateSecond.add(partner);
        bedCandidateCenters.add(center);
        return true;
    }

    Vec3 findBedPartner(Vec3 bed) {
        for (int[] offset : BED_HORIZONTAL_OFFSETS) {
            Vec3 candidate = bed.offset(offset[0], offset[1], offset[2]);
            if (isBedBlock(world.getBlockAt(candidate))) return candidate;
        }
        return null;
    }

    void selectNearestHomeBed(Vec3 playerPosition) {
        if (playerPosition == null || bedCandidateCenters.isEmpty()) return;

        int bestIndex = -1;
        double bestDistance = Double.MAX_VALUE;
        for (int i = 0; i < bedCandidateCenters.size(); i++) {
            Vec3 center = bedCandidateCenters.get(i);
            if (center == null) continue;
            double distance = playerPosition.distanceToSq(center);
            if (distance < bestDistance) {
                bestDistance = distance;
                bestIndex = i;
            }
        }

        if (bestIndex < 0) return;
        homeBedFirst = bedCandidateFirst.get(bestIndex);
        homeBedSecond = bedCandidateSecond.get(bestIndex);
        homeBedCenter = bedCandidateCenters.get(bestIndex);
        homeScanInProgress = false;
        client.log("[BedAlert] Home bed selected at " + formatPosition(homeBedCenter)
            + " ignoredPlayers=" + ignoredPlayerKeys.size());
    }

    void markInitiallyIgnoredPlayers(Entity localPlayer, List<Entity> players) {
        Vec3 localPosition = localPlayer.getPosition();
        if (localPosition == null) return;

        for (Entity player : players) {
            if (player == null || player.isUser || player.isDead()) continue;
            Vec3 position = player.getPosition();
            String key = getPlayerKey(player);
            if (position != null && key != null
                && localPosition.distanceToSq(position) <= INITIAL_IGNORE_RANGE_SQ) {
                ignoredPlayerKeys.add(key);
            }
        }
    }

    void updateThreatAlerts(Entity localPlayer, List<Entity> players, long now) {
        double alertRange = modules.getSlider(getScriptName(), "Alert range");
        double alertRangeSq = alertRange * alertRange;
        long cooldownMs = (long) (modules.getSlider(getScriptName(), "Alert cooldown") * 1000.0);
        boolean hasActiveTargets = false;
        String selfColor = getNametagColor(localPlayer);

        for (Entity player : players) {
            if (player == null || player.isUser || player.isDead()) continue;

            String key = getPlayerKey(player);
            if (key == null || ignoredPlayerKeys.contains(key)) continue;

            Vec3 position = player.getPosition();
            if (position == null) continue;
            double distanceSq = homeBedCenter.distanceToSq(position);
            if (distanceSq > alertRangeSq) continue;

            String color = getNametagColor(player);
            if (color == null || "7".equals(color) || color.equals(selfColor)) continue;

            hasActiveTargets = true;
            Long lastAlert = lastAlertTimes.get(key);
            if (lastAlert == null || now - lastAlert >= cooldownMs) {
                int distance = (int) Math.round(Math.sqrt(distanceSq));
                String colorName = minecraftColorName(color);
                client.report("§c" + AdninLanguage.text("Bed under threat") + " §8· §" + color
                    + AdninLanguage.text(colorName) + " §8· §e" + distance + " m",
                    ">>Bed INC! (" + distance + "m) " + colorName);
                lastAlertTimes.put(key, now);
                alertSentForCurrentWave = true;
            }
        }

        if (!hasActiveTargets && hadActiveTargets && alertSentForCurrentWave) {
            client.report("§a" + AdninLanguage.text("Bed is safe"), "Bed Saved");
            alertSentForCurrentWave = false;
        }
        hadActiveTargets = hasActiveTargets;
    }

    void checkLoadedHomeBedState(Entity localPlayer) {
        if (homeBedCenter == null || localPlayer == null) return;
        Vec3 localPosition = localPlayer.getPosition();
        if (localPosition == null || localPosition.distanceToSq(homeBedCenter) > 4096.0) return;

        Block first = world.getBlockAt(homeBedFirst);
        Block second = world.getBlockAt(homeBedSecond);
        if ((first != null && !isBedBlock(first)) || (second != null && !isBedBlock(second))) {
            stopForDestroyedBed();
        }
    }

    boolean isHomeBedBlockPosition(Vec3 position) {
        if (position == null) return false;
        Vec3 block = position.floor();
        return (homeBedFirst != null && block.equals(homeBedFirst))
            || (homeBedSecond != null && block.equals(homeBedSecond));
    }

    void stopForDestroyedBed() {
        if (stoppedForDestroyedBed) return;
        stoppedForDestroyedBed = true;
        alertingArmed = false;
        hadActiveTargets = false;
        alertSentForCurrentWave = false;
        lastAlertTimes.clear();
        client.log("[BedAlert] Home bed destroyed; alerts stopped for this game.");
    }

    boolean isBedwarsGameRunning() {
        if (!world.exists()) return false;

        String mode = world.getMode();
        if ("BEDWARS_GAME".equalsIgnoreCase(mode)) return true;
        if ("BEDWARS_PREGAME".equalsIgnoreCase(mode)) return false;

        String title = stripText(world.getTitleText()).toLowerCase();
        if (title.contains("victory") || title.contains("defeat")
            || title.contains("game over")) return false;

        List<String> scoreboard = world.getScoreboard();
        if (scoreboard == null || scoreboard.isEmpty()) return false;

        boolean bedwarsBoard = false;
        boolean activeSignal = false;
        boolean waitingSignal = false;
        for (String line : scoreboard) {
            String clean = stripText(line).trim().toLowerCase();
            if (clean.contains("bed wars") || clean.contains("bedwars")) bedwarsBoard = true;
            if (clean.contains("starting in") || clean.startsWith("players:")) waitingSignal = true;
            if (clean.contains("diamond ii") || clean.contains("emerald ii")
                || clean.contains("final kills") || isBedwarsTeamLine(clean)) activeSignal = true;
        }
        return bedwarsBoard && activeSignal && !waitingSignal;
    }

    boolean isBedwarsTeamLine(String line) {
        if (line == null || line.length() < 3) return false;
        return line.contains("red:")
            || line.contains("blue:")
            || line.contains("green:")
            || line.contains("yellow:")
            || line.contains("aqua:")
            || line.contains("white:")
            || line.contains("pink:")
            || line.contains("gray:")
            || line.contains("grey:");
    }

    String getNametagColor(Entity player) {
        String rawName = safeString(player.getName());
        String code = extractColorCode(player.getDisplayName(), rawName);

        if (code != null) return code;
        NetworkPlayer networkPlayer = player.getNetworkPlayer();
        if (networkPlayer != null) {
            String networkName = safeString(networkPlayer.getName());
            if (!networkName.isEmpty()) rawName = networkName;
            code = extractColorCode(networkPlayer.getDisplayName(), rawName);
        }
        return code;
    }

    String extractColorCode(String formatted, String rawName) {
        if (formatted == null || formatted.isEmpty()) return null;

        int scanLimit = formatted.length();
        if (rawName != null && !rawName.isEmpty()) {
            int nameIndex = formatted.indexOf(rawName);
            if (nameIndex >= 0) scanLimit = nameIndex;
        }

        String lastColor = null;
        for (int i = 0; i + 1 < scanLimit; i++) {
            char marker = formatted.charAt(i);
            if (marker != '\u00A7' && marker != '&') continue;
            char code = Character.toLowerCase(formatted.charAt(i + 1));
            if ((code >= '0' && code <= '9') || (code >= 'a' && code <= 'f')) {
                lastColor = "" + code;
            } else if (code == 'r') {
                lastColor = null;
            }
            i++;
        }
        return lastColor;
    }

    String minecraftColorName(String code) {
        if ("0".equals(code)) return "Black";
        if ("1".equals(code)) return "Dark Blue";
        if ("2".equals(code)) return "Dark Green";
        if ("3".equals(code)) return "Dark Aqua";
        if ("4".equals(code)) return "Dark Red";
        if ("5".equals(code)) return "Dark Purple";
        if ("6".equals(code)) return "Gold";
        if ("7".equals(code)) return "Gray";
        if ("8".equals(code)) return "Dark Gray";
        if ("9".equals(code)) return "Blue";
        if ("a".equals(code)) return "Green";
        if ("b".equals(code)) return "Aqua";
        if ("c".equals(code)) return "Red";
        if ("d".equals(code)) return "Pink";
        if ("e".equals(code)) return "Yellow";
        if ("f".equals(code)) return "White";
        return "Unknown";
    }

    String getPlayerKey(Entity player) {
        if (player == null) return null;
        String uuid = safeString(player.getUUID()).trim();
        if (!uuid.isEmpty()) return "u:" + uuid.toLowerCase();
        String name = safeString(player.getName()).trim();
        return name.isEmpty() ? null : "n:" + name.toLowerCase();
    }

    boolean isBedBlock(Block block) {
        if (block == null) return false;
        return isBedText(block.name) || isBedText(block.type);
    }

    boolean isBedText(String value) {
        if (value == null) return false;
        String text = value.toLowerCase();
        if (text.contains("bedrock")) return false;
        return "bed".equals(text)
            || text.endsWith(":bed")
            || text.endsWith(".bed")
            || text.contains("blockbed")
            || text.contains("bed_block");
    }

    String blockKey(Vec3 position) {
        Vec3 block = position.floor();
        return (int) block.x + "," + (int) block.y + "," + (int) block.z;
    }

    String formatPosition(Vec3 position) {
        if (position == null) return "null";
        return util.round(position.x, 1) + ","
            + util.round(position.y, 1) + ","
            + util.round(position.z, 1);
    }

    String safeString(String value) {
        return value == null ? "" : value;
    }

    String stripText(String value) {
        if (value == null) return "";
        String stripped = util.strip(value);
        return stripped == null ? value : stripped;
    }
}
