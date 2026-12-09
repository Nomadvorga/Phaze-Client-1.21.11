package vorga.phazeclient.implement.update;

/** A verified update entry selected for the running Minecraft version. */
public record UpdateCandidate(
        String version,
        String minecraftVersion,
        String fileName,
        String downloadUrl,
        String sha512,
        Source source) {

    public enum Source {
        MODRINTH,
        GITHUB
    }
}
