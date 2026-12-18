package com.tradewind.ch16;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import java.util.stream.IntStream;

import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noMethods;

/**
 * Architecture fitness functions: these fail the build when the design erodes, long before a human review would.
 * The class path of this module contains the chapters the capstone is ALLOWED to use (2, 3, 12, 14, 15).
 */
@AnalyzeClasses(packages = "com.tradewind", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureFitnessTest {

    private static String[] chapterPackages(int... numbers) {
        return java.util.Arrays.stream(numbers).mapToObj(n -> String.format("com.tradewind.ch%02d..", n)).toArray(String[]::new);
    }

    private static final String[] ALL_CHAPTERS = chapterPackages(IntStream.rangeClosed(1, 15).toArray());
    private static final String[] APPROVED = chapterPackages(2, 3, 12, 14, 15);
    private static final String[] NOT_APPROVED = chapterPackages(1, 4, 5, 6, 7, 8, 9, 10, 11, 13);

    /** Dependencies point one way: the capstone uses chapters, chapters never know the capstone exists. */
    @ArchTest
    static final ArchRule chaptersNeverDependOnTheCapstone = noClasses()
            .that().resideInAnyPackage(ALL_CHAPTERS)
            .should().dependOnClassesThat().resideInAPackage("com.tradewind.ch16..");

    /** The facade is an integration point for exactly the five chapters it was designed around. */
    @ArchTest
    static final ArchRule capstoneOnlyUsesApprovedChapters = noClasses()
            .that().resideInAPackage("com.tradewind.ch16..")
            .should().dependOnClassesThat().resideInAnyPackage(NOT_APPROVED);

    /** The ADR catalogue and the failure review are plain data: no dependency on code they describe. */
    @ArchTest
    static final ArchRule governanceIsPureData = noClasses()
            .that().resideInAPackage("com.tradewind.ch16.governance..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "com.tradewind.ch16", "com.tradewind.ch02..", "com.tradewind.ch03..", "com.tradewind.ch12..",
                    "com.tradewind.ch14..", "com.tradewind.ch15..");

    /** Chapter types must not leak out of the facade's public API: callers see only the facade's own records. */
    @ArchTest
    static final ArchRule facadeApiExposesNoChapterTypes = noMethods()
            .that().areDeclaredIn(TradewindPlatform.class).and().arePublic()
            .should().haveRawReturnType(resideInAnyPackage(APPROVED));

    /** Failures cross the facade as one exception type; raw chapter exceptions must not be declared or thrown out. */
    @ArchTest
    static final ArchRule facadeMethodsDeclareNoCheckedOrChapterExceptions = methods()
            .that().areDeclaredIn(TradewindPlatform.class).and().arePublic()
            .should().notDeclareThrowableOfType(resideInAnyPackage(APPROVED));

    /** Production code does not print: observability goes through the metrics registry and trace context. */
    @ArchTest
    static final ArchRule noStandardStreamsInProductionCode = noClasses()
            .that().resideInAPackage("com.tradewind.ch16..")
            .should().accessField(System.class, "out")
            .orShould().accessField(System.class, "err");
}
