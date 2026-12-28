package org.asciidoc.intellij.bibliography;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Finds the entries of a BibTeX file and the position of their citation keys.
 * This is a scanner and not a parser. It doesn't validate the fields of an entry, but it knows enough
 * about the syntax to skip text inside of entries that looks like an entry.
 */
public final class BibTexScanner {
  private static final Set<String> NO_ENTRY_TYPES = Set.of("comment", "string", "preamble");

  private BibTexScanner() {
  }

  public static List<BibTexEntry> scan(CharSequence text) {
    List<BibTexEntry> result = new ArrayList<>();
    int length = text.length();
    int i = 0;
    while (i < length) {
      if (text.charAt(i) != '@') {
        i++;
        continue;
      }
      i++;
      int typeStart = i;
      while (i < length && isLetter(text.charAt(i))) {
        i++;
      }
      if (i == typeStart) {
        continue;
      }
      String type = text.subSequence(typeStart, i).toString().toLowerCase(Locale.ROOT);
      i = skipBlanks(text, i);
      if (i >= length || (text.charAt(i) != '{' && text.charAt(i) != '(')) {
        continue;
      }
      char open = text.charAt(i);
      i++;
      if (!NO_ENTRY_TYPES.contains(type)) {
        i = skipBlanks(text, i);
        int keyStart = i;
        while (i < length && isKeyCharacter(text.charAt(i))) {
          i++;
        }
        if (i > keyStart) {
          result.add(new BibTexEntry(text.subSequence(keyStart, i).toString(), type, keyStart));
        }
      }
      i = skipBody(text, i, open);
    }
    return result;
  }

  private static boolean isLetter(char c) {
    return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z');
  }

  private static boolean isKeyCharacter(char c) {
    return !Character.isWhitespace(c) && c != ',' && c != '{' && c != '}' && c != '(' && c != ')' && c != '=';
  }

  private static int skipBlanks(CharSequence text, int i) {
    while (i < text.length() && Character.isWhitespace(text.charAt(i))) {
      i++;
    }
    return i;
  }

  /**
   * Skip the rest of an entry whose opening delimiter has been consumed.
   * Braces inside of the entry are balanced, so that an entry type inside of a field value is ignored.
   *
   * @return the position after the closing delimiter, or the end of the text if the entry isn't closed
   */
  private static int skipBody(CharSequence text, int start, char open) {
    int braces = open == '{' ? 1 : 0;
    int i = start;
    while (i < text.length()) {
      char c = text.charAt(i);
      if (c == '{') {
        braces++;
      } else if (c == '}') {
        braces--;
        if (braces == 0 && open == '{') {
          return i + 1;
        }
      } else if (c == ')' && braces == 0 && open == '(') {
        return i + 1;
      }
      i++;
    }
    return i;
  }
}
