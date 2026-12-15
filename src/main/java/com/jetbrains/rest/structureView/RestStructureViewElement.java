package com.jetbrains.rest.structureView;

import consulo.annotation.access.RequiredReadAction;
import consulo.util.concurrent.coroutine.Coroutine;
import consulo.navigation.NavigationResult;
import consulo.navigation.NavigationRequest;
import consulo.navigation.NavigateOptions;
import com.jetbrains.rest.psi.RestElement;
import com.jetbrains.rest.psi.RestTitle;
import consulo.fileEditor.structureView.StructureViewTreeElement;
import consulo.language.icon.IconDescriptorUpdaters;
import consulo.language.psi.NavigatablePsiElement;
import consulo.language.psi.PsiElement;
import consulo.language.psi.PsiElementVisitor;
import consulo.localize.LocalizeValue;
import consulo.navigation.ItemPresentation;
import consulo.ui.image.Image;
import org.jspecify.annotations.Nullable;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Handles nodes in ReST Structure View.
 * User : catherine
 */
public class RestStructureViewElement implements StructureViewTreeElement {

    private NavigatablePsiElement myElement;

    public RestStructureViewElement(NavigatablePsiElement element) {
        myElement = element;
    }

    @Override
    public NavigatablePsiElement getValue() {
        return myElement;
    }

    @Override
    public Coroutine<NavigationRequest, NavigationResult> navigateAsync() {
        return myElement.navigateAsync();
    }

    @Override
    @RequiredReadAction
    public NavigateOptions calcNavigateOptions() {
        return myElement.calcNavigateOptions();
    }

    @Override
    public StructureViewTreeElement[] getChildren() {
        final Set<RestElement> childrenElements = new LinkedHashSet<RestElement>();
        myElement.acceptChildren(new PsiElementVisitor() {
            @Override
            public void visitElement(PsiElement element) {
                if (element instanceof RestTitle && ((RestTitle) element).getName() != null) {
                    childrenElements.add((RestElement) element);
                }
                else {
                    element.acceptChildren(this);
                }
            }
        });
        StructureViewTreeElement[] children = new StructureViewTreeElement[childrenElements.size()];
        int i = 0;
        for (RestElement element : childrenElements) {
            children[i] = new RestStructureViewElement(element);
            i += 1;
        }

        return children;
    }

    @Override
    public ItemPresentation getPresentation() {
        return new ItemPresentation() {
            @Override
            public LocalizeValue getPresentableText() {
                return LocalizeValue.ofNullable(myElement.getName());
            }

            @Override
            public @Nullable Image getIcon() {
                return IconDescriptorUpdaters.getIcon(myElement, 0);
            }
        };
    }
}
