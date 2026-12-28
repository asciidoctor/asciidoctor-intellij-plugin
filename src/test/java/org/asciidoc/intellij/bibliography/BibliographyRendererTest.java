package org.asciidoc.intellij.bibliography;

import org.junit.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

public class BibliographyRendererTest {

  private static final String BIB = """
    @article{Newell1991,
      author = {Newell, Allen},
      title = {Unified theories of cognition},
      year = {1991}
    }

    @book{Aa2017,
      author = {Aa, Bb},
      title = {A book},
      year = {2017}
    }
    """;

  @Test
  public void shouldRenderACitationInApaStyle() {
    BibliographyRenderer renderer = BibliographyRenderer.create(BIB);
    assertThat(renderer).isNotNull();
    assertThat(renderer.citation("Newell1991")).isEqualTo("(Newell, 1991)");
    assertThat(renderer.citation("Aa2017")).isEqualTo("(Aa, 2017)");
  }

  @Test
  public void shouldRenderTheSameCitationEveryTime() {
    BibliographyRenderer renderer = BibliographyRenderer.create(BIB);
    assertThat(renderer).isNotNull();
    assertThat(renderer.citation("Newell1991")).isEqualTo("(Newell, 1991)");
    assertThat(renderer.citation("Aa2017")).isEqualTo("(Aa, 2017)");
    assertThat(renderer.citation("Newell1991")).isEqualTo("(Newell, 1991)");
  }

  @Test
  public void shouldKnowTheIds() {
    BibliographyRenderer renderer = BibliographyRenderer.create(BIB);
    assertThat(renderer).isNotNull();
    assertThat(renderer.citation("Unknown2020")).isNull();
  }

  @Test
  public void shouldRenderAllEntriesSortedByAuthor() {
    BibliographyRenderer renderer = BibliographyRenderer.create(BIB);
    assertThat(renderer).isNotNull();
    List<BibliographyRenderer.Entry> entries = renderer.bibliography();
    assertThat(entries).extracting(BibliographyRenderer.Entry::id).containsExactly("Aa2017", "Newell1991");
    assertThat(entries).extracting(BibliographyRenderer.Entry::citation).containsExactly("(Aa, 2017)", "(Newell, 1991)");
    assertThat(entries.get(0).reference()).contains("Aa, B.").contains("(2017)").contains("A book");
    assertThat(entries.get(1).reference()).contains("Newell, A.").contains("(1991)").contains("Unified theories of cognition");
  }

  @Test
  public void shouldRenderAnEmptyBibliography() {
    BibliographyRenderer renderer = BibliographyRenderer.create("");
    assertThat(renderer).isNotNull();
    assertThat(renderer.bibliography()).isEmpty();
    assertThat(renderer.citation("Newell1991")).isNull();
  }
}
