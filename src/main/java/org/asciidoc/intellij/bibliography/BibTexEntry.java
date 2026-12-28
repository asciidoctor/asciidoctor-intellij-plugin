package org.asciidoc.intellij.bibliography;

/**
 * An entry of a BibTeX file.
 *
 * @param id     the citation key
 * @param type   the entry type in lower case, for example <code>article</code>
 * @param offset the offset of the citation key in the file
 */
public record BibTexEntry(String id, String type, int offset) {
}
