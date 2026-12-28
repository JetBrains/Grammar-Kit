/*
 * Copyright 2011-present Greg Shrago
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.intellij.grammar.test;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiNamedElement;
import org.jetbrains.annotations.*;

import java.util.List;

public class UtilMethods {
  public abstract static class BroadBase implements PsiElement {}
  public abstract static class NamedBase implements PsiNamedElement {}

  public static <TElement extends PsiNamedElement> TElement setName(TElement element, @NonNls String name) {
    return element;
  }

  public static PsiElement general(PsiElement element) { return element; }
  public static PsiElement clash(PsiElement element, List<String> values) { return element; }
  public static <T extends PsiNamedElement> T clash(T element, List<PsiElement> values) { return element; }
  public static PsiElement preferred(PsiElement element, String value) { return element; }
  public static <T extends PsiNamedElement> T preferred(T element, String name) { return element; }

  public static <T extends PsiNamedElement> T reversed(T element, String name) { return element; }
  public static PsiElement reversed(PsiElement element, String value) { return element; }
  public static <T extends PsiNamedElement> T repeated(T element, T other) { return other; }
  public static <T extends PsiNamedElement> T nested(T element, List<T> values) { return element; }
  public static <T extends PsiNamedElement> List<T> children(T element) { return null; }
  public static <T extends PsiNamedElement, U extends T> T related(T element, U other) { return other; }
  public static <T extends PsiNamedElement & X> T intersection(T element) { return element; }
  public static <T extends List<String>> T parameterized(T element) { return element; }
  public static <T> T unbounded(T element) { return element; }

  interface X { }

  interface Y { }

  class Z extends Exception { }

  public static <T extends X & Y> void foo0(Object bar, T param) throws Z, RuntimeException { }
  public static <T> void foo1(Object bar, T param) { }
  public static <T, K> void foo2(Object bar, T param, K k) { }
  public static <T extends X, K extends Y> void foo3(Object bar, T param, K k) { }
  public static <@Nls @NonNls T extends @Nls @NonNls X & @NonNls @Nls Y, @Nls @NonNls K> @Nls String foo4(
    Object bar, @Nls @NonNls T param, @Nls @NonNls K k) { return null; }
  public static <@Nls @NonNls T, @Nls @NonNls K extends @Nls @NonNls X & @NonNls @Nls Y> @Nls String foo5(
    Object bar, @Nls @NonNls T param, @Nls @NonNls K k) { return null; }
  public static @NotNull @Nls List<? super @NotNull @Nls String> @Nullable @Unmodifiable [][] foo6(
    Object bar, @NotNull @Nls List<? super @NotNull @Nls String> @Nullable @Unmodifiable [][] args) {
    return null;
  }
}
