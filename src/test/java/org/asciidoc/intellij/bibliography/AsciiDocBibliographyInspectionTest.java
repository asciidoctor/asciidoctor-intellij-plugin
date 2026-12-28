package org.asciidoc.intellij.bibliography;

import com.intellij.lang.annotation.HighlightSeverity;
import org.asciidoc.intellij.inspections.AsciiDocBibliographyUnknownEntryInspection;

import java.util.List;

/**
 * AP2: The editor warns about identifiers in a <code>cite:</code> macro that are not in the bibliography.
 */
public class AsciiDocBibliographyInspectionTest extends AsciiDocBibliographyTestBase {

  @Override
  public void setUp() throws Exception {
    super.setUp();
    myFixture.enableInspections(AsciiDocBibliographyUnknownEntryInspection.class);
  }

  public void testUnknownIdIsReported() {
    component(null);
    open("cite:[Unknown2020]");
    assertEquals(List.of("Unknown2020|Unknown bibliography entry 'Unknown2020'"), warnings());
  }

  public void testKnownIdsAreNotReported() {
    component(null);
    open("""
      A cite:[Newell1991] and cite:[Aa2017].
      """);
    assertEmpty(warnings());
  }

  public void testOnlyTheIdIsReportedNotTheLocator() {
    component(null);
    open("cite:[Unknown2020, page=42]");
    assertEquals(List.of("Unknown2020|Unknown bibliography entry 'Unknown2020'"), warnings());
  }

  public void testSurroundingBlanksAreNotPartOfTheReport() {
    component(null);
    open("cite:[ Unknown2020 , page=42]");
    assertEquals(List.of("Unknown2020|Unknown bibliography entry 'Unknown2020'"), warnings());
  }

  public void testEveryUnknownMacroIsReported() {
    component(null);
    open("cite:[One2020] and cite:[Newell1991] and cite:[Two2020]");
    assertEquals(List.of(
      "One2020|Unknown bibliography entry 'One2020'",
      "Two2020|Unknown bibliography entry 'Two2020'"), warnings());
  }

  public void testUsesTheDatabaseFromTheAntoraYaml() {
    component("./literatur.bib");
    open("cite:[Custom2020] cite:[Newell1991]");
    assertEquals(List.of("Newell1991|Unknown bibliography entry 'Newell1991'"), warnings());
  }

  public void testNothingIsReportedWithoutABibliographyFile() {
    myFixture.addFileToProject("antora.yml", "name: test\nversion: 1.0\n");
    open("cite:[Unknown2020]");
    assertEmpty(warnings());
  }

  public void testNothingIsReportedOutsideOfAntora() {
    myFixture.addFileToProject("bibliography.bib", DEFAULT_BIB);
    myFixture.configureByText("test.adoc", "cite:[Unknown2020]");
    assertEmpty(warnings());
  }

  public void testOtherMacrosAreNotChecked() {
    component(null);
    open("kbd:[Unknown2020] and cite:[]");
    assertEmpty(warnings());
  }

  public void testGroupsAreNotChecked() {
    component(null);
    open("cite:[Newell1991]+[Unknown2020]");
    assertEmpty(warnings());
  }

  private List<String> warnings() {
    return myFixture.doHighlighting().stream()
      .filter(info -> HighlightSeverity.WARNING.equals(info.getSeverity()))
      .filter(info -> info.getDescription() != null && info.getDescription().startsWith("Unknown bibliography entry"))
      .map(info -> info.getText() + "|" + info.getDescription())
      .toList();
  }
}
