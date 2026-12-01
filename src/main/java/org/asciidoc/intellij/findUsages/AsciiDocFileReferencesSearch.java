package org.asciidoc.intellij.findUsages;

import com.intellij.openapi.application.QueryExecutorBase;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiDirectory;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiReference;
import com.intellij.psi.ResolveResult;
import com.intellij.psi.impl.cache.CacheManager;
import com.intellij.psi.search.FilenameIndex;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.LocalSearchScope;
import com.intellij.psi.search.SearchScope;
import com.intellij.psi.search.UsageSearchContext;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.stubs.StubIndex;
import com.intellij.util.Processor;
import org.asciidoc.intellij.psi.AsciiDocAttributeDeclaration;
import org.asciidoc.intellij.psi.AsciiDocAttributeDeclarationKeyIndex;
import org.asciidoc.intellij.psi.AsciiDocSearchScope;
import org.asciidoc.intellij.psi.AsciiDocUtil;
import org.asciidoc.intellij.psi.AttributeDeclaration;
import org.asciidoc.intellij.psi.search.AsciiDocAntoraPlaybookIndex;
import org.asciidoc.intellij.AsciiDocWrapper;
import org.asciidoc.intellij.file.AsciiDocFileType;
import org.asciidoc.intellij.psi.AsciiDocFileReference;
import org.asciidoc.intellij.psi.HasFileReference;
import org.asciidoc.intellij.threading.AsciiDocProcessUtil;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class AsciiDocFileReferencesSearch extends QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters> {
  private static final int MIN_LENGTH = 3;

  protected AsciiDocFileReferencesSearch() {
    super(false);
  }

  @Override
  public void processQuery(@NotNull ReferencesSearch.SearchParameters parameters,
                           @NotNull Processor<? super PsiReference> consumer) {
    PsiElement target = parameters.getElementToSearch();
    if (!(target instanceof PsiFile) && !(target instanceof PsiDirectory)) {
      return;
    }
    AsciiDocProcessUtil.runInReadActionWithWriteActionPriority(() -> {
      if (!target.isValid()) {
        return;
      }
      SearchScope scope = parameters.getEffectiveSearchScope();
      if (scope instanceof GlobalSearchScope globalScope) {
        GlobalSearchScope projectScope = globalScope.intersectWith(GlobalSearchScope.projectScope(target.getProject()));
        Set<String> candidates = findCandidateAttributes(target, projectScope);
        Set<VirtualFile> files = new LinkedHashSet<>();
        for (String candidate : candidates) {
          ProgressManager.checkCanceled();
          for (PsiFile psiFile : CacheManager.getInstance(target.getProject())
            .getFilesWithWord(candidate, UsageSearchContext.ANY, projectScope, false)) {
            if (psiFile.getFileType() == AsciiDocFileType.INSTANCE) {
              files.add(psiFile.getVirtualFile());
            }
          }
        }
        for (VirtualFile file : files) {
          ProgressManager.checkCanceled();
          PsiFile psiFile = PsiManager.getInstance(target.getProject()).findFile(file);
          if (psiFile != null && !search(psiFile, target, consumer)) {
            return;
          }
        }
      } else if (scope instanceof LocalSearchScope localScope) {
        for (PsiElement root : localScope.getScope()) {
          PsiFile file = root.getContainingFile();
          if (file != null && file.getFileType() == AsciiDocFileType.INSTANCE && !search(root, target, consumer)) {
            return;
          }
        }
      }
    });
  }

  /**
   * Find attributes whose value could contribute to a reference to the target, using only the stub index.
   * This avoids resolving every reference in every file.
   */
  private static Set<String> findCandidateAttributes(PsiElement target, GlobalSearchScope scope) {
    Project project = target.getProject();
    VirtualFile targetFile = target instanceof PsiFile psiFile ? psiFile.getVirtualFile()
      : target instanceof PsiDirectory dir ? dir.getVirtualFile() : null;
    if (targetFile == null) {
      return new LinkedHashSet<>();
    }
    String path = targetFile.getPath().toLowerCase(Locale.ROOT);
    String name = targetFile.isDirectory() ? targetFile.getName() : targetFile.getNameWithoutExtension();
    name = name.toLowerCase(Locale.ROOT);
    Map<String, List<String>> valuesByName = new HashMap<>();
    GlobalSearchScope asciiDocScope = scope.intersectWith(new AsciiDocSearchScope(project).restrictedByAsciiDocFileType());
    for (String key : StubIndex.getInstance().getAllKeys(AsciiDocAttributeDeclarationKeyIndex.KEY, project)) {
      ProgressManager.checkCanceled();
      for (AsciiDocAttributeDeclaration declaration : AsciiDocAttributeDeclarationKeyIndex.getInstance().getDeclarations(key, project, asciiDocScope)) {
        String value = declaration.getAttributeValue();
        if (value != null && !value.isBlank()) {
          valuesByName.computeIfAbsent(key, k -> new ArrayList<>()).add(value.toLowerCase(Locale.ROOT));
        }
      }
    }
    // attributes from Antora component descriptors and playbooks are not part of the stub index
    List<AttributeDeclaration> antoraAttributes = new ArrayList<>();
    for (VirtualFile antoraYml : FilenameIndex.getVirtualFilesByName(AsciiDocUtil.ANTORA_YML, scope)) {
      antoraAttributes.addAll(AsciiDocWrapper.getAntoraComponentDescriptorAsciiDocAttributes(project, antoraYml));
    }
    for (VirtualFile playbook : AsciiDocAntoraPlaybookIndex.getVirtualFiles(project)) {
      antoraAttributes.addAll(AsciiDocWrapper.getAntoraPlaybookAsciiDocAttributes(project, playbook));
    }
    for (AttributeDeclaration declaration : antoraAttributes) {
      String value = declaration.getAttributeValue();
      if (value != null && !value.isBlank()) {
        valuesByName.computeIfAbsent(declaration.getAttributeName().toLowerCase(Locale.ROOT), k -> new ArrayList<>())
          .add(value.toLowerCase(Locale.ROOT));
      }
    }
    Set<String> result = new LinkedHashSet<>();
    boolean changed = true;
    while (changed) {
      changed = false;
      for (Map.Entry<String, List<String>> entry : valuesByName.entrySet()) {
        if (result.contains(entry.getKey())) {
          continue;
        }
        for (String value : entry.getValue()) {
          if (matches(value, path, name, result)) {
            result.add(entry.getKey());
            changed = true;
            break;
          }
        }
      }
    }
    return result;
  }

  private static boolean matches(String value, String path, String name, Set<String> candidates) {
    for (String candidate : candidates) {
      // an attribute built from another attribute that is already a candidate
      if (value.contains("{" + candidate + "}")) {
        return true;
      }
    }
    if (value.contains("{")) {
      return false;
    }
    return (!name.isEmpty() && value.contains(name)) || (value.length() >= MIN_LENGTH && path.contains(value));
  }

  private boolean search(PsiElement root, PsiElement target, Processor<? super PsiReference> consumer) {
    if (!root.textContains('{')) {
      return true;
    }
    return PsiTreeUtil.processElements(root, element -> {
      ProgressManager.checkCanceled();
      if (element instanceof HasFileReference && element.textContains('{')) {
        for (PsiReference reference : element.getReferences()) {
          if (reference instanceof AsciiDocFileReference fileReference) {
            for (ResolveResult result : fileReference.multiResolve(false)) {
              if (target.getManager().areElementsEquivalent(target, result.getElement())) {
                if (!consumer.process(reference)) {
                  return false;
                }
                break;
              }
            }
          }
        }
      }
      return true;
    });
  }
}
