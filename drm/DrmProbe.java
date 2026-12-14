import local.audio.atmosdrm.DrmCapabilities;

public final class DrmProbe {
    public static void main(String[] args) {
        if (!new DrmCapabilities(System.out::println).run()) {
            System.exit(1);
        }
    }
}
