package devteam;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Colored, stage-friendly console output with a live spinner. */
final class Console {

    static final String RESET = "\u001B[0m", BOLD = "\u001B[1m", GREY = "\u001B[90m", RED = "\u001B[31m",
            GREEN = "\u001B[32m", YELLOW = "\u001B[33m", BLUE = "\u001B[34m", MAGENTA = "\u001B[35m",
            CYAN = "\u001B[36m";

    /** Animate only in a real terminal; print plain lines when the output is redirected to a file. */
    static final boolean TTY = System.console() != null;

    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "spinner");
        t.setDaemon(true);
        return t;
    });

    private Console() {}

    static void banner(String title, String subtitle) {
        String line = "═".repeat(Math.max(title.length(), subtitle.length()) + 4);
        System.out.println(BOLD + "╔" + line + "╗" + RESET);
        System.out.println(BOLD + "║  " + pad(title, line.length() - 2) + "║" + RESET);
        System.out.println(BOLD + "║  " + RESET + GREY + pad(subtitle, line.length() - 2) + RESET + BOLD + "║" + RESET);
        System.out.println(BOLD + "╚" + line + "╝" + RESET);
    }

    static void section(String icon, String color, String title) {
        System.out.println();
        System.out.println(color + BOLD + icon + "  " + title + RESET);
    }

    static void info(String s)  { System.out.println("   " + s); }
    static void ok(String s)    { System.out.println(GREEN + "   ✔ " + s + RESET); }
    static void warn(String s)  { System.out.println(YELLOW + "   ⚠ " + s + RESET); }
    static void error(String s) { System.out.println(RED + "   ✖ " + s + RESET); }
    static void dim(String s)   { System.out.println(GREY + "     " + s + RESET); }

    static Spinner spin(String text) { return new Spinner(text); }

    static final class Spinner {
        private static final String[] FRAMES = {"⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏"};
        private final String text;
        private final long start = System.currentTimeMillis();
        private final ScheduledFuture<?> task;
        private int frame = 0;

        private Spinner(String text) {
            this.text = text;
            if (TTY) {
                task = TIMER.scheduleAtFixedRate(() -> System.out.print("\r\u001B[2K   " + CYAN
                        + FRAMES[frame++ % FRAMES.length] + RESET + " " + text + GREY + "  "
                        + Math.round(seconds()) + "s" + RESET), 0, 120, TimeUnit.MILLISECONDS);
            } else {
                task = null;
                System.out.println("   … " + text);
            }
        }

        double seconds() { return (System.currentTimeMillis() - start) / 1000.0; }

        void done(String detail) {
            stop();
            System.out.printf("%s   ✔ %s%s %s(%s, %.1fs)%s%n", GREEN, text, RESET, GREY, detail, seconds(), RESET);
        }

        void fail(String detail) {
            stop();
            System.out.printf("%s   ✖ %s%s %s(%s, %.1fs)%s%n", RED, text, RESET, GREY, detail, seconds(), RESET);
        }

        private void stop() {
            if (task == null) return;
            task.cancel(false);
            try { Thread.sleep(130); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            System.out.print("\r\u001B[2K");
        }
    }

    private static String pad(String s, int width) {
        return s + " ".repeat(Math.max(0, width - s.length()));
    }
}
