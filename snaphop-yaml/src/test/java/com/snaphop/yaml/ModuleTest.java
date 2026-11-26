package com.snaphop.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.module.ModuleDescriptor;
import java.util.List;
import org.junit.jupiter.api.Test;

/// The module requires only what it says: no `jdk.unsupported` (so no
/// `sun.misc.Unsafe`), and nothing native. If native code is ever needed,
/// it goes through the FFM API (Panama), and this test changes on purpose.
class ModuleTest {

  @Test
  void requiresOnlyThese() {
    Module module = Yaml.class.getModule();
    ModuleDescriptor d = java.util.Objects.requireNonNull(module.getDescriptor());
    assertEquals(List.of("java.base", "org.jspecify"), d.requires().stream().map(ModuleDescriptor.Requires::name).sorted().toList());
    assertEquals(List.of("com.snaphop.yaml"), d.exports().stream().map(ModuleDescriptor.Exports::source).toList());
    assertEquals(false, module.isNativeAccessEnabled());
  }
}
