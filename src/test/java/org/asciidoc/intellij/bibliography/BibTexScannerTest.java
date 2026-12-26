package org.asciidoc.intellij.bibliography;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class BibTexScannerTest {

  @Test
  public void shouldFindEntriesWithIdTypeAndOffset() {
    String text = "@article{Newell1991,\n  title = {Unified theories of cognition}\n}\n\n@book{Aa2017,\n  title = {A book}\n}\n";
    List<BibTexEntry> entries = BibTexScanner.scan(text);
    assertThat(entries).extracting(BibTexEntry::id).containsExactly("Newell1991", "Aa2017");
    assertThat(entries).extracting(BibTexEntry::type).containsExactly("article", "book");
    assertThat(entries).extracting(BibTexEntry::offset)
      .containsExactly(text.indexOf("Newell1991"), text.indexOf("Aa2017"));
  }

  @Test
  public void shouldSkipCommentStringAndPreamble() {
    String text = "@comment{ignored,}\n@string{foo = \"bar\"}\n@preamble{\"x\"}\n@misc{Real2020,\n}\n";
    assertThat(BibTexScanner.scan(text)).extracting(BibTexEntry::id).containsExactly("Real2020");
  }

  @Test
  public void shouldAcceptParenthesesAsDelimiters() {
    String text = "@book(Paren2020,\n  title = {x}\n)\n";
    assertThat(BibTexScanner.scan(text)).extracting(BibTexEntry::id).containsExactly("Paren2020");
  }

  @Test
  public void shouldAcceptWhitespaceAndNormalizeTheTypeToLowerCase() {
    String text = "@Article  {   Spaced2020  ,\n}\n";
    List<BibTexEntry> entries = BibTexScanner.scan(text);
    assertThat(entries).extracting(BibTexEntry::id).containsExactly("Spaced2020");
    assertThat(entries).extracting(BibTexEntry::type).containsExactly("article");
    assertThat(entries.get(0).offset()).isEqualTo(text.indexOf("Spaced2020"));
  }

  @Test
  public void shouldAcceptSpecialCharactersInIds() {
    String text = "@misc{closed-loop_2020:a.b,\n}\n";
    assertThat(BibTexScanner.scan(text)).extracting(BibTexEntry::id).containsExactly("closed-loop_2020:a.b");
  }

  @Test
  public void shouldIgnoreAtSignsInsideEntries() {
    String text = "@article{Outer2020,\n  title = {Use @misc{fake, x} here},\n  note = \"mail@example.org\"\n}\n@book{After2021,\n}\n";
    assertThat(BibTexScanner.scan(text)).extracting(BibTexEntry::id).containsExactly("Outer2020", "After2021");
  }

  @Test
  public void shouldReturnWhatWasFoundForIncompleteInput() {
    assertThat(BibTexScanner.scan("@article{Open2020,\n  title = {unclosed")).extracting(BibTexEntry::id)
      .containsExactly("Open2020");
    assertThat(BibTexScanner.scan("@article{")).isEmpty();
    assertThat(BibTexScanner.scan("@")).isEmpty();
    assertThat(BibTexScanner.scan("")).isEmpty();
  }

  @Test
  public void shouldIgnoreTextOutsideOfEntries() {
    String text = "Some text with an @ sign and an e-mail me@example.org\n@misc{Only2020,\n}\n";
    assertThat(BibTexScanner.scan(text)).extracting(BibTexEntry::id).containsExactly("Only2020");
  }
}
