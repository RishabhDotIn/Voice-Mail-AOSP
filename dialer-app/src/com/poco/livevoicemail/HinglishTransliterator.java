package com.poco.livevoicemail;

public final class HinglishTransliterator {
    private static final String[] INDEPENDENT_VOWELS = new String[16];
    private static final String[] MATRAS = new String[16];
    private static final String[] CONSONANTS = new String[40];

    static {
        // U+0904..U+0914
        INDEPENDENT_VOWELS[0] = "a";    // ऄ
        INDEPENDENT_VOWELS[1] = "a";    // अ
        INDEPENDENT_VOWELS[2] = "aa";   // आ
        INDEPENDENT_VOWELS[3] = "i";    // इ
        INDEPENDENT_VOWELS[4] = "ee";   // ई
        INDEPENDENT_VOWELS[5] = "u";    // उ
        INDEPENDENT_VOWELS[6] = "oo";   // ऊ
        INDEPENDENT_VOWELS[7] = "ri";   // ऋ
        INDEPENDENT_VOWELS[8] = "li";   // ऌ
        INDEPENDENT_VOWELS[9] = "e";    // ऍ
        INDEPENDENT_VOWELS[10] = "e";   // ऎ
        INDEPENDENT_VOWELS[11] = "e";   // ए
        INDEPENDENT_VOWELS[12] = "ai";  // ऐ
        INDEPENDENT_VOWELS[13] = "o";   // ऑ
        INDEPENDENT_VOWELS[14] = "o";   // ऒ
        INDEPENDENT_VOWELS[15] = "o";   // ओ

        // U+093E..U+094C mapped by (ch - 0x093E)
        MATRAS[0] = "aa";  // ा
        MATRAS[1] = "i";   // ि
        MATRAS[2] = "ee";  // ी
        MATRAS[3] = "u";   // ु
        MATRAS[4] = "oo";  // ू
        MATRAS[5] = "ri";  // ृ
        MATRAS[6] = "ri";  // ॄ
        MATRAS[7] = "e";   // ॅ
        MATRAS[8] = "e";   // ॆ
        MATRAS[9] = "e";   // े
        MATRAS[10] = "ai"; // ै
        MATRAS[11] = "o";  // ॉ
        MATRAS[12] = "o";  // ॊ
        MATRAS[13] = "o";  // ो
        MATRAS[14] = "au"; // ौ

        // U+0915..U+0939 mapped by (ch - 0x0915)
        CONSONANTS[0] = "k";    CONSONANTS[1] = "kh";  CONSONANTS[2] = "g";   CONSONANTS[3] = "gh";  CONSONANTS[4] = "n";
        CONSONANTS[5] = "ch";   CONSONANTS[6] = "chh"; CONSONANTS[7] = "j";   CONSONANTS[8] = "jh";  CONSONANTS[9] = "n";
        CONSONANTS[10] = "t";   CONSONANTS[11] = "th"; CONSONANTS[12] = "d";  CONSONANTS[13] = "dh"; CONSONANTS[14] = "n";
        CONSONANTS[15] = "t";   CONSONANTS[16] = "th"; CONSONANTS[17] = "d";  CONSONANTS[18] = "dh"; CONSONANTS[19] = "n";
        CONSONANTS[20] = "n";   CONSONANTS[21] = "p";  CONSONANTS[22] = "ph"; CONSONANTS[23] = "b";  CONSONANTS[24] = "bh";
        CONSONANTS[25] = "m";   CONSONANTS[26] = "y";  CONSONANTS[27] = "r";  CONSONANTS[28] = "r";  CONSONANTS[29] = "l";
        CONSONANTS[30] = "l";   CONSONANTS[31] = "l";  CONSONANTS[32] = "v";  CONSONANTS[33] = "sh"; CONSONANTS[34] = "sh";
        CONSONANTS[35] = "s";   CONSONANTS[36] = "h";
    }

    private HinglishTransliterator() {}

    public static String toHinglish(String input) {
        if (input == null || input.isEmpty() || !containsDevanagari(input)) {
            return input == null ? "" : input;
        }
        StringBuilder out = new StringBuilder(input.length() + 16);
        int i = 0;
        int n = input.length();
        while (i < n) {
            char c = input.charAt(i);
            if (isDevanagari(c)) {
                int end = i + 1;
                while (end < n && isDevanagari(input.charAt(end))) {
                    end++;
                }
                appendDevanagariWord(input, i, end, out);
                i = end;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static boolean containsDevanagari(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (isDevanagari(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean isDevanagari(char c) {
        return c >= '\u0900' && c <= '\u097F';
    }

    private static boolean isConsonant(char c) {
        return (c >= '\u0915' && c <= '\u0939') || (c >= '\u0958' && c <= '\u095F');
    }

    private static boolean isMatra(char c) {
        return c >= '\u093E' && c <= '\u094C';
    }

    private static String consonantRoman(char c, boolean withNukta) {
        if (withNukta) {
            switch (c) {
                case '\u0915': return "q";
                case '\u0916': return "kh";
                case '\u0917': return "gh";
                case '\u091C': return "z";
                case '\u0921': return "r";
                case '\u0922': return "rh";
                case '\u092B': return "f";
                case '\u092F': return "y";
                default: break;
            }
        }
        switch (c) {
            case '\u0958': return "q";
            case '\u0959': return "kh";
            case '\u095A': return "gh";
            case '\u095B': return "z";
            case '\u095C': return "r";
            case '\u095D': return "rh";
            case '\u095E': return "f";
            case '\u095F': return "y";
            default:
                int idx = c - '\u0915';
                return (idx >= 0 && idx < CONSONANTS.length && CONSONANTS[idx] != null)
                        ? CONSONANTS[idx] : "";
        }
    }

    private static void appendDevanagariWord(String s, int start, int end, StringBuilder out) {
        int i = start;
        while (i < end) {
            char c = s.charAt(i);
            if (c == '\u0964' || c == '\u0965') {
                out.append('.');
                i++;
                continue;
            }
            if (c >= '\u0966' && c <= '\u096F') {
                out.append((char) ('0' + (c - '\u0966')));
                i++;
                continue;
            }
            if (c == '\u0902' || c == '\u0901') { // anusvara / chandrabindu
                char next = (i + 1 < end) ? s.charAt(i + 1) : 0;
                out.append((next == '\u092A' || next == '\u092B' || next == '\u092C'
                        || next == '\u092D' || next == '\u092E') ? 'm' : 'n');
                i++;
                continue;
            }
            if (c == '\u0903') {
                out.append('h');
                i++;
                continue;
            }
            if (c >= '\u0904' && c <= '\u0914') {
                out.append(c == '\u0914' ? "au" : INDEPENDENT_VOWELS[c - '\u0904']);
                i++;
                continue;
            }
            if (!isConsonant(c)) {
                i++;
                continue;
            }

            boolean nukta = (i + 1 < end && s.charAt(i + 1) == '\u093C');
            if (nukta) {
                i++;
            }

            // Special high-frequency conjuncts in Hindi: क्ष, त्र, ज्ञ
            if (i + 2 < end && s.charAt(i + 1) == '\u094D') {
                char nextC = s.charAt(i + 2);
                if (c == '\u0915' && nextC == '\u0937') {
                    out.append("ksh");
                    i += 2;
                    c = nextC;
                } else if (c == '\u091C' && nextC == '\u091E') {
                    out.append("gy");
                    i += 2;
                    c = nextC;
                } else {
                    out.append(consonantRoman(c, nukta));
                    i += 2;
                    continue;
                }
            } else {
                out.append(consonantRoman(c, nukta));
                i++;
            }

            if (i < end && s.charAt(i) == '\u094D') {
                i++;
                continue;
            }
            if (i < end && isMatra(s.charAt(i))) {
                out.append(MATRAS[s.charAt(i) - '\u093E']);
                i++;
                continue;
            }

            // Schwa retention: keep 'a' unless consonant sits at the end of a polysyllabic word
            boolean isWordStart = (out.length() > 0 && i - 1 == start) || (i == start + (nukta ? 2 : 1));
            boolean atWordEnd = (i >= end)
                    || (i + 1 == end && (s.charAt(i) == '\u0902' || s.charAt(i) == '\u0901'));
            boolean nextFollowedByMatraOrHalant = (i + 1 < end)
                    && (isMatra(s.charAt(i)) || s.charAt(i) == '\u094D');
            if (!atWordEnd && !nextFollowedByMatraOrHalant) {
                // Skip medial schwa only before final short syllable consonant+vowel at end
                boolean nextEndsWithVowelMatra = (i + 2 == end) && isConsonant(s.charAt(i))
                        && isMatra(s.charAt(i + 1)) && !isWordStart;
                if (!nextEndsWithVowelMatra) {
                    out.append('a');
                }
            } else if (isWordStart && atWordEnd && (c == '\u0928' || c == '\u0939' || c == '\u0935')) {
                out.append('a');
            }
        }
    }
}
