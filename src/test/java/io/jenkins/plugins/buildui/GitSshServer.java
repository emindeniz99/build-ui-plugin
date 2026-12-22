package io.jenkins.plugins.buildui;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.PublicKey;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.apache.sshd.common.config.keys.KeyUtils;
import org.apache.sshd.common.config.keys.PublicKeyEntry;
import org.apache.sshd.common.keyprovider.KeyPairProvider;
import org.apache.sshd.server.Environment;
import org.apache.sshd.server.ExitCallback;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.channel.ChannelSession;
import org.apache.sshd.server.command.Command;

/**
 * Serves the repositories in one folder over SSH on the loopback address,
 * with git's own {@code git upload-pack}, to one user with one key. Apache
 * MINA is on the test classpath through the Git client plugin.
 */
final class GitSshServer implements AutoCloseable {

    /** The user name of every login that was tried. */
    final List<String> logins = new CopyOnWriteArrayList<>();
    private final SshServer ssh = SshServer.setUpDefaultServer();
    private final KeyPair host = KeyUtils.generateKeyPair(KeyPairProvider.SSH_RSA, 2048);

    GitSshServer(Path root, String user, PublicKey key) throws Exception {
        ssh.setHost("127.0.0.1");
        ssh.setKeyPairProvider(KeyPairProvider.wrap(host));
        ssh.setPublickeyAuthenticator((name, offered, session) -> {
            logins.add(name);
            return name.equals(user) && KeyUtils.compareKeys(offered, key);
        });
        ssh.setCommandFactory((channel, command) -> new UploadPack(root, command));
        ssh.start();
    }

    String url(String repository) {
        return "ssh://git@127.0.0.1:" + ssh.getPort() + "/" + repository;
    }

    /** The line a known_hosts file has for this server. */
    String knownHost() {
        return "[127.0.0.1]:" + ssh.getPort() + " " + PublicKeyEntry.toString(host.getPublic());
    }

    @Override
    public void close() throws IOException {
        ssh.stop(true);
    }

    private static final class UploadPack implements Command {
        private static final Pattern COMMAND = Pattern.compile("git-upload-pack '/([a-z.]+)'");
        private final Path root;
        private final String command;
        private InputStream in;
        private OutputStream out;
        private ExitCallback exit;
        private Process process;

        UploadPack(Path root, String command) {
            this.root = root;
            this.command = command;
        }

        @Override
        public void setInputStream(InputStream in) {
            this.in = in;
        }

        @Override
        public void setOutputStream(OutputStream out) {
            this.out = out;
        }

        @Override
        public void setErrorStream(OutputStream err) {}

        @Override
        public void setExitCallback(ExitCallback callback) {
            this.exit = callback;
        }

        @Override
        public void start(ChannelSession channel, Environment env) throws IOException {
            Matcher m = COMMAND.matcher(command);
            if (!m.matches()) {
                exit.onExit(127);
                return;
            }
            process = new ProcessBuilder("git", "upload-pack", root.resolve(m.group(1)).toString())
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start();
            thread(() -> {
                try (OutputStream to = process.getOutputStream()) {
                    pump(in, to);
                }
            });
            thread(() -> {
                pump(process.getInputStream(), out);
                exit.onExit(process.waitFor());
            });
        }

        private static void pump(InputStream from, OutputStream to) throws IOException {
            byte[] buffer = new byte[8192];
            for (int n = from.read(buffer); n >= 0; n = from.read(buffer)) {
                to.write(buffer, 0, n);
                to.flush();
            }
        }

        private interface Work {
            void run() throws Exception;
        }

        private static void thread(Work work) {
            Thread thread = new Thread(() -> {
                try {
                    work.run();
                } catch (Exception e) {
                    // The client hung up.
                }
            }, "git-ssh-test");
            thread.setDaemon(true);
            thread.start();
        }

        @Override
        public void destroy(ChannelSession channel) {
            if (process != null) {
                process.destroy();
            }
        }
    }
}
