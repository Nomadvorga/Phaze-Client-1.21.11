package vorga.phazeclient.implement.update;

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
