package org.asciidoc.intellij.bibliography;

import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

public class AsciiDocBibliographyHeaderTest {

  @Test
  public void shouldReadAttributesOfTheHeader() {
    Map<String, String> attributes = AsciiDocBibliography.headerAttributes(
      "= Title\n:bibliography-database: refs.bib\n:bibliography-page: bibliography.adoc\n\ncite:[a]\n");
    assertThat(attributes).containsEntry("bibliography-database", "refs.bib")
      .containsEntry("bibliography-page", "bibliography.adoc");
  }

  @Test
  public void shouldReadAttributesBeforeTheTitle() {
    assertThat(AsciiDocBibliography.headerAttributes(":bibliography-database: refs.bib\n= Title\n\ntext"))
      .containsEntry("bibliography-database", "refs.bib");
  }

  @Test
  public void shouldReadAttributesAfterBlankLinesAtTheTopOfTheFile() {
    // like a partial without a title: attribute entries separated by blank lines, before the first content
    Map<String, String> attributes = AsciiDocBibliography.headerAttributes(
      ":translate: x\n\n:bibliography-database: {docdir}/t.bib\n// :bibliography-page: bibliography.adoc\n\n== Section\n\n:bibliography-page: late.adoc\n");
    assertThat(attributes).containsEntry("bibliography-database", "{docdir}/t.bib").doesNotContainKey("bibliography-page");
    assertThat(AsciiDocBibliography.headerAttributes("= Title\n\n:bibliography-database: refs.bib\n\ntext"))
      .containsEntry("bibliography-database", "refs.bib");
  }

  @Test
  public void shouldStopAtTheFirstContent() {
    assertThat(AsciiDocBibliography.headerAttributes("= Title\n\ntext\n:bibliography-database: refs.bib\n")).isEmpty();
    assertThat(AsciiDocBibliography.headerAttributes("text\n:bibliography-database: refs.bib\n")).isEmpty();
    assertThat(AsciiDocBibliography.headerAttributes("== Section\n:bibliography-database: refs.bib\n")).isEmpty();
    assertThat(AsciiDocBibliography.headerAttributes("= Title\n= Second\n:bibliography-database: refs.bib\n")).isEmpty();
  }

  @Test
  public void shouldKeepTheLastValueAndTrimIt() {
    assertThat(AsciiDocBibliography.headerAttributes(":bibliography-database: a.bib\n:bibliography-database:   b.bib  \n"))
      .containsEntry("bibliography-database", "b.bib");
  }

  @Test
  public void shouldSkipCommentsAndKeepTheAttributeReferenceUnresolved() {
    assertThat(AsciiDocBibliography.headerAttributes("// a comment\n:bibliography-page: {docfile}\n"))
      .containsEntry("bibliography-page", "{docfile}");
  }

  @Test
  public void shouldWorkWithWindowsLineEndings() {
    assertThat(AsciiDocBibliography.headerAttributes("= Title\r\n:bibliography-database: refs.bib\r\n\r\ntext"))
      .containsEntry("bibliography-database", "refs.bib");
  }

  @Test
  public void shouldIgnoreUnsetAttributesAndOtherLines() {
    assertThat(AsciiDocBibliography.headerAttributes(":bibliography-database!:\n:!bibliography-page:\ntext: no attribute\n"))
      .isEmpty();
    assertThat(AsciiDocBibliography.headerAttributes(":bibliography-database: a.bib\n:bibliography-database!:\n"))
      .isEmpty();
    assertThat(AsciiDocBibliography.headerAttributes(":!x:\n:bibliography-database: a.bib\n"))
      .containsEntry("bibliography-database", "a.bib");
    assertThat(AsciiDocBibliography.headerAttributes("")).isEmpty();
  }

  @Test
  public void shouldAcceptAuthorAndRevisionLinesAfterTheTitle() {
    assertThat(AsciiDocBibliography.headerAttributes("= Title\nJane Doe <jane@example.org>\nv1.0, 2020-01-01\n:bibliography-database: a.bib\n"))
      .containsEntry("bibliography-database", "a.bib");
  }

  @Test
  public void shouldKnowTheAttributesOfTheFile() {
    assertThat(AsciiDocBibliography.builtIns("/docs/sub/page.adoc"))
      .containsEntry("docfile", "/docs/sub/page.adoc")
      .containsEntry("docdir", "/docs/sub")
      .containsEntry("docname", "page")
      .containsEntry("docfilesuffix", ".adoc");
    assertThat(AsciiDocBibliography.builtIns("page.adoc")).containsEntry("docdir", "").containsEntry("docname", "page");
  }

  @Test
  public void shouldExpandReferencesToTheAttributesOfTheFile() {
    Map<String, String> builtIns = AsciiDocBibliography.builtIns("/docs/sub/page.adoc");
    assertThat(AsciiDocBibliography.expand("{docdir}/refs.bib", Map.of(), builtIns)).isEqualTo("/docs/sub/refs.bib");
    assertThat(AsciiDocBibliography.expand("{docname}.bib", Map.of(), builtIns)).isEqualTo("page.bib");
    assertThat(AsciiDocBibliography.expand("{docfile}", Map.of(), builtIns)).isEqualTo("/docs/sub/page.adoc");
  }

  @Test
  public void shouldExpandReferencesToOtherAttributesOfTheHeader() {
    assertThat(AsciiDocBibliography.expand("{dir}/x.bib", Map.of("dir", "refs"), Map.of())).isEqualTo("refs/x.bib");
    assertThat(AsciiDocBibliography.expand("{a}", Map.of("a", "{b}/1", "b", "c"), Map.of())).isEqualTo("c/1");
  }

  @Test
  public void shouldKeepUnknownReferencesAndStopAtCycles() {
    assertThat(AsciiDocBibliography.expand("{unknown}/x.bib", Map.of(), Map.of())).isEqualTo("{unknown}/x.bib");
    assertThat(AsciiDocBibliography.expand("{a}", Map.of("a", "{a}"), Map.of())).contains("{a}");
    assertThat(AsciiDocBibliography.expand("no reference", Map.of(), Map.of())).isEqualTo("no reference");
  }
}
