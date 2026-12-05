package com.example.cil.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

/**
 * The core logic may only touch canonical types (brief, Part B.2). These rules fail the build if
 * the core, the canonical model, the port or the dispatcher reach into a vendor adapter.
 */
@AnalyzeClasses(packages = "com.example.cil", importOptions = ImportOption.DoNotIncludeTests.class)
class VendorBlindCoreTest {

    @ArchTest
    static final ArchRule coreIsVendorBlind = noClasses()
            .that().resideInAnyPackage("..cil.core..", "..cil.dispatch..", "..cil.port..", "..cil.store..",
                    "..cil.canonical..", "..cil.api..", "..cil.ops..")
            .should().dependOnClassesThat().resideInAnyPackage("..cil.adapter..", "..cil.simulate..");

    @ArchTest
    static final ArchRule canonicalDependsOnNothingInternal = noClasses()
            .that().resideInAPackage("..cil.canonical..")
            .should().dependOnClassesThat().resideInAnyPackage("..cil.core..", "..cil.port..", "..cil.store..",
                    "..cil.dispatch..", "org.springframework..");

    @ArchTest
    static final ArchRule adaptersDoNotTalkToEachOther = noClasses()
            .that().resideInAPackage("..cil.adapter.salesforce..")
            .should().dependOnClassesThat().resideInAPackage("..cil.adapter.hubspot..");
}
