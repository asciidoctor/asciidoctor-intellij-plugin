package org.asciidoc.intellij.bibliography;

import org.junit.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The references to attributes in the values of the page, as the editor expands them (the preview leaves this to Asciidoctor).
 */
public class AsciiDocBibliographyHeaderTest {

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
  public void shouldExpandReferencesToOtherAttributesOfThePage() {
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
