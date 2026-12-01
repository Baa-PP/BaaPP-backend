package com.agrotech.oviapp

import com.agrotech.oviapp.domain.model.Role
import com.agrotech.oviapp.domain.service.BirthAntiFraudPolicy
import com.agrotech.oviapp.domain.service.ZootechnicalCalculator
import com.tngtech.archunit.core.importer.ClassFileImporter
import com.tngtech.archunit.core.importer.ImportOption
import com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate

class ArchitectureAndDomainTest {

    private val productionClasses = ClassFileImporter()
        .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
        .importPackages("com.agrotech.oviapp")

    @Test
    fun `domain ring never depends on outer layers or frameworks`() {
        noClasses()
            .that().resideInAPackage("..domain..")
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "..application..",
                "..infrastructure..",
                "..presentation..",
                "org.springframework..",
                "software.amazon..",
                "jakarta.persistence..",
                "jakarta.validation..",
                "jakarta.servlet..",
                "com.fasterxml.jackson..",
                "com.google.firebase..",
                "org.dhatim.fastexcel..",
            )
            .check(productionClasses)
    }

    @Test
    fun `application layer never depends on presentation, infrastructure, JPA, or Spring web or data`() {
        noClasses()
            .that().resideInAPackage("..application..")
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "..presentation..",
                "..infrastructure..",
                "jakarta.persistence..",
                "org.springframework.web..",
                "org.springframework.data..",
            )
            .check(productionClasses)
    }

    @Test
    fun `presentation layer never depends on infrastructure, JPA, or Spring data`() {
        noClasses()
            .that().resideInAPackage("..presentation..")
            .should().dependOnClassesThat()
            .resideInAnyPackage(
                "..infrastructure..",
                "jakarta.persistence..",
                "org.springframework.data..",
            )
            .check(productionClasses)
    }

    @Test
    fun `infrastructure layer never depends on presentation`() {
        noClasses()
            .that().resideInAPackage("..infrastructure..")
            .should().dependOnClassesThat()
            .resideInAnyPackage("..presentation..")
            .check(productionClasses)
    }

    @Test
    fun `Melendez Excel formulas match baseline values`() {
        assertEquals(275, ZootechnicalCalculator.cycleIntervalDays(35, 150, 60, 30))
        assertEquals(
            112,
            ZootechnicalCalculator.fatteningDays(BigDecimal("45.0"), BigDecimal("17.0"), BigDecimal("0.250"))
        )
        assertEquals(
            BigDecimal("0.8800"),
            ZootechnicalCalculator.pregnancyRate(pregnantEwes = 88, exposedEwes = 100)
        )
    }

    @Test
    fun `BirthAntiFraudPolicy blocks births older than 30 days and producer edits`() {
        val today = LocalDate.of(2026, 10, 1)
        assertThrows(IllegalArgumentException::class.java) {
            BirthAntiFraudPolicy.validateInitialRegistration(LocalDate.of(2026, 8, 30), today, "s3://photo.jpg")
        }
        assertThrows(IllegalArgumentException::class.java) {
            BirthAntiFraudPolicy.validateLockedCorrection(Role.OWNER, "s3://photo.jpg", "Error de dedo")
        }
        BirthAntiFraudPolicy.validateLockedCorrection(Role.ASSOCIATION_SUPERUSER, "s3://photo.jpg", "Parto gemelar verificado")
    }
}
