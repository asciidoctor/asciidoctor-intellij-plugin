package org.asciidoc.intellij.bibliography;

import com.intellij.psi.PsiFile;
import org.asciidoc.intellij.inspections.AsciiDocCodeInsightFixtureTestCase;

/**
 * Sets up a small Antora component with a bibliography for the tests of the cite macro.
 */
public abstract class AsciiDocBibliographyTestBase extends AsciiDocCodeInsightFixtureTestCase {

  protected static final String DEFAULT_BIB = """
    @article{Newell1991,
      author = {Newell, Allen},
      title = {Unified theories of cognition},
      year = {1991}
    }

    @article{Newell1992,
      author = {Newell, Allen},
      title = {Another article},
      year = {1992}
    }

    @book{Aa2017,
      author = {Aa, Bb},
      title = {A book},
      year = {2017}
    }
    """;

  protected static final String CUSTOM_BIB = """
    @misc{Custom2020,
      author = {Cc, Dd},
      title = {Custom},
      year = {2020}
    }
    """;

  /**
   * Create an Antora component. Without a database, the default <code>bibliography.bib</code> is used.
   *
   * @param database value for the attribute <code>bibliography-database</code> in the <code>antora.yml</code>, or null
   */
  protected void component(String database) {
    StringBuilder antora = new StringBuilder("name: test\nversion: 1.0\n");
    if (database != null) {
      antora.append("asciidoc:\n  attributes:\n    bibliography-database: ").append(database).append("\n");
    }
    myFixture.addFileToProject("antora.yml", antora.toString());
    if (database == null) {
      myFixture.addFileToProject("bibliography.bib", DEFAULT_BIB);
    } else {
      myFixture.addFileToProject(database.replaceFirst("^\\./", ""), CUSTOM_BIB);
      // the default bibliography must not be used when a database is configured
      myFixture.addFileToProject("bibliography.bib", DEFAULT_BIB);
    }
  }

  private int counter;

  /**
   * Open a page of the Antora component. The marker <code>&lt;caret&gt;</code> positions the caret.
   */
  protected void open(String textWithCaret) {
    String marker = "<caret>";
    int caret = textWithCaret.indexOf(marker);
    String content = textWithCaret.replace(marker, "");
    PsiFile file = myFixture.addFileToProject("modules/ROOT/pages/test" + counter++ + ".adoc", content);
    myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
    if (caret >= 0) {
      myFixture.getEditor().getCaretModel().moveToOffset(caret);
    }
  }

  @Override
  protected String getBasePath() {
    return "bibliography";
  }
}
