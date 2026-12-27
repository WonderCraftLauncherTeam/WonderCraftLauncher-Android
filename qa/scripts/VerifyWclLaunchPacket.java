/**
 * 本地组包验证（不依赖 Android 设备）：
 * WclAndroidPathLayoutFactory + LaunchConfigFactory.buildFromInstalled，
 * 按与壳侧 WclLaunchPacket.from(LaunchConfig) 相同的字段提取摘要。
 */
import com.WCL.launcher.core.launch.LaunchConfig;
import com.WCL.launcher.core.launch.LaunchConfigExtras;
import com.WCL.launcher.core.launch.LaunchConfigFactory;
import com.WCL.launcher.core.launch.LaunchKind;
import com.WCL.launcher.core.path.PathLayout;
import com.WCL.launcher.core.path.WclAndroidPathLayoutFactory;
import com.WCL.launcher.core.session.AccountSession;
import com.WCL.launcher.core.session.AccountType;
import com.WCL.launcher.core.session.OfflineUuid;

import java.io.File;
import java.io.FileWriter;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class VerifyWclLaunchPacket {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("wcl-block2-verify").toFile();
        root.deleteOnExit();
        PathLayout layout = new WclAndroidPathLayoutFactory().create(root.getAbsolutePath());
        String versionId = "1.21.1";
        writeMinimalVersionJson(new File(layout.versionJson(versionId)));
        Files.writeString(new File(layout.clientJar(versionId)).toPath(), "fake-jar");

        String username = "Alex";
        String uuid = OfflineUuid.INSTANCE.fromUsername(username);
        AccountSession session = new AccountSession(
                "offline-" + uuid,
                username,
                uuid,
                "secret-token-do-not-log",
                AccountType.OFFLINE
        );
        LaunchConfigExtras extras = new LaunchConfigExtras(
                "/opt/jdk/bin/java",
                "gl4es",
                null,
                2.0f,
                "builtin",
                Collections.singletonList("-Xmx1G"),
                Arrays.asList("--server", "play.example.com", "--port", "25565"),
                LaunchKind.MINECRAFT
        );

        LaunchConfig config = new LaunchConfigFactory().buildFromInstalled(versionId, layout, session, extras);
        String logged = config.toString();

        check(config.getKind() == LaunchKind.MINECRAFT, "kind");
        check(versionId.equals(config.getVersionId()), "versionId");
        check(username.equals(config.getUsername()), "username");
        check(uuid.equals(config.getUuid()), "uuid");
        check(layout.nativesDir(versionId).equals(config.getNativesDir()), "nativesDir");
        check(layout.getAssets().equals(config.getAssetsDir()), "assetsDir");
        check("/opt/jdk/bin/java".equals(config.getJavaPath()), "javaPath");
        check("gl4es".equals(config.getRendererId()), "rendererId");
        check(layout.getLogDir().equals(config.getLogDir()), "logDir");
        check(config.getLogDir().endsWith("/log"), "logDir suffix");
        check(!config.getLogDir().contains("/.minecraft/log"), "logDir not under .minecraft");
        check(layout.getGameDir().endsWith("/.minecraft"), "gameDir");
        check(layout.getGameDir().equals(config.getSpec().getWorkingDir()), "workingDir");
        check(Float.valueOf(2.0f).equals(config.getScaleFactor()), "scaleFactor");
        check("builtin".equals(config.getController()), "controller");
        check("net.minecraft.client.main.Main".equals(config.getSpec().getMainClass()), "mainClass");
        check(!logged.contains("secret-token-do-not-log"), "token leaked in toString: " + logged);
        check(!logged.contains(session.getAccessToken()), "accessToken leaked");
        check(logged.contains("<redacted>"), "missing redaction");
        List<String> redactedGame = LaunchConfig.Companion.redactArgs(config.getSpec().getGameArgs());
        check(!redactedGame.contains(session.getAccessToken()), "token in redacted gameArgs");

        String dumped = packetDump(config, logged);
        for (String name : Arrays.asList(
                "FCLConfig", "FCLauncher", "FCLBridge", "MenuType",
                "com.mio.data.Renderer", "Profiles", "Accounts")) {
            check(!dumped.contains(name), "leaked " + name);
        }

        System.out.println("OK packet");
        System.out.println("layout.root=" + layout.getRoot());
        System.out.println("layout.gameDir=" + layout.getGameDir());
        System.out.println("layout.logDir=" + layout.getLogDir());
        System.out.println(dumped);
        System.out.println("config.toString=" + logged);

        try {
            new LaunchConfigFactory().buildFromInstalled("no-such", layout, session, new LaunchConfigExtras(null, null, null, null, null, java.util.Collections.emptyList(), java.util.Collections.emptyList(), LaunchKind.MINECRAFT));
            throw new AssertionError("expected IllegalArgumentException for missing version json");
        } catch (IllegalArgumentException ex) {
            String msg = String.valueOf(ex.getMessage());
            check(msg.contains("version json missing"), "unexpected message: " + msg);
            System.out.println("OK missing-json error: " + msg);
        }
    }

    private static String packetDump(LaunchConfig config, String logged) {
        return "packet.kind=" + config.getKind().name() + "\n"
                + "packet.versionId=" + config.getVersionId() + "\n"
                + "packet.username=" + config.getUsername() + "\n"
                + "packet.uuid=" + config.getUuid() + "\n"
                + "packet.nativesDir=" + config.getNativesDir() + "\n"
                + "packet.assetsDir=" + config.getAssetsDir() + "\n"
                + "packet.javaPath=" + config.getJavaPath() + "\n"
                + "packet.rendererId=" + config.getRendererId() + "\n"
                + "packet.logDir=" + config.getLogDir() + "\n"
                + "packet.scaleFactor=" + config.getScaleFactor() + "\n"
                + "packet.controller=" + config.getController() + "\n"
                + "packet.mainClass=" + config.getSpec().getMainClass() + "\n"
                + "packet.workingDir=" + config.getSpec().getWorkingDir() + "\n"
                + "packet.classpathSize=" + config.getSpec().getClasspath().size() + "\n"
                + "packet.jvmArgs=" + LaunchConfig.Companion.redactArgs(config.getSpec().getJvmArgs()) + "\n"
                + "packet.gameArgs=" + LaunchConfig.Companion.redactArgs(config.getSpec().getGameArgs());
    }

    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError(msg);
    }

    private static void writeMinimalVersionJson(File file) throws Exception {
        file.getParentFile().mkdirs();
        try (FileWriter w = new FileWriter(file)) {
            w.write("{\n"
                    + "  \"id\": \"1.21.1\",\n"
                    + "  \"type\": \"release\",\n"
                    + "  \"mainClass\": \"net.minecraft.client.main.Main\",\n"
                    + "  \"assets\": \"17\",\n"
                    + "  \"libraries\": [\n"
                    + "    {\n"
                    + "      \"name\": \"com.example:lib:1.0\",\n"
                    + "      \"downloads\": {\n"
                    + "        \"artifact\": { \"path\": \"com/example/lib/1.0/lib-1.0.jar\" }\n"
                    + "      }\n"
                    + "    }\n"
                    + "  ],\n"
                    + "  \"arguments\": {\n"
                    + "    \"jvm\": [\"-Djava.library.path=${natives_directory}\"],\n"
                    + "    \"game\": [\n"
                    + "      \"--username\", \"${auth_player_name}\",\n"
                    + "      \"--version\", \"${version_name}\",\n"
                    + "      \"--gameDir\", \"${game_directory}\",\n"
                    + "      \"--assetsDir\", \"${assets_root}\",\n"
                    + "      \"--uuid\", \"${auth_uuid}\",\n"
                    + "      \"--accessToken\", \"${auth_access_token}\"\n"
                    + "    ]\n"
                    + "  }\n"
                    + "}\n");
        }
    }
}
