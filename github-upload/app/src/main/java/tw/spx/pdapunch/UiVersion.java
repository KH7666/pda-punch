package tw.spx.pdapunch;

final class UiVersion {
    private UiVersion() { }

    static boolean isNewer(String left, String right) {
        int[] a = parse(left);
        int[] b = parse(right);
        if (a == null || b == null) return false;
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int av = i < a.length ? a[i] : 0;
            int bv = i < b.length ? b[i] : 0;
            if (av != bv) return av > bv;
        }
        return false;
    }

    private static int[] parse(String value) {
        if (value == null || !value.matches("\\d+(?:\\.\\d+){1,3}")) return null;
        String[] parts = value.split("\\.");
        int[] numbers = new int[parts.length];
        try {
            for (int i = 0; i < parts.length; i++) numbers[i] = Integer.parseInt(parts[i]);
            return numbers;
        } catch (NumberFormatException ignored) { return null; }
    }
}
