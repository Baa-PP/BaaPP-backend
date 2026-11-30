package com.agrotech.oviapp.sync.application

import com.agrotech.oviapp.animals.domain.AnimalPolicy
import com.agrotech.oviapp.animals.domain.AnimalRepositoryPort
import com.agrotech.oviapp.domain.exception.BusinessConflictException
import com.agrotech.oviapp.domain.exception.BusinessRuleViolationException
import com.agrotech.oviapp.domain.exception.DomainValidationException
import com.agrotech.oviapp.domain.exception.ResourceNotFoundException
import com.agrotech.oviapp.domain.model.AnimalStatus
import com.agrotech.oviapp.domain.model.ReproductiveStatus
import com.agrotech.oviapp.domain.model.Sex
import com.agrotech.oviapp.sync.domain.SyncBirthCreatePayload
import com.agrotech.oviapp.sync.domain.SyncBirthLambPayload
import com.agrotech.oviapp.sync.domain.SyncBirthLambRecord
import com.agrotech.oviapp.sync.domain.SyncBirthPersistencePort
import com.agrotech.oviapp.sync.domain.SyncBirthPolicy
import com.agrotech.oviapp.sync.domain.SyncBirthRecord
import com.agrotech.oviapp.weights.domain.WeightMeasurement
import com.agrotech.oviapp.weights.domain.WeightMilestone
import com.agrotech.oviapp.weights.domain.WeightRepositoryPort
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

@Service
class RegisterSyncBirthUseCase(
    private val animalRepository: AnimalRepositoryPort,
    private val weightRepository: WeightRepositoryPort,
    private val birthPersistencePort: SyncBirthPersistencePort,
    private val clock: Clock,
) {
    fun execute(
        ranchId: UUID,
        actorUsername: String,
        payload: SyncBirthCreatePayload,
    ) {
        val birthId = payload.id ?: UUID.randomUUID()
        if (birthPersistencePort.existsBirthById(birthId)) {
            throw BusinessConflictException(
                code = "BIRTH_ID_ALREADY_EXISTS",
                message = "Ya existe un parto registrado con el identificador proporcionado.",
            )
        }

        val rawEvidencePhotoKey = payload.evidencePhotoS3Key?.takeIf { it.isNotBlank() }
            ?: throw DomainValidationException(
                code = "MISSING_BIRTH_EVIDENCE",
                message = "Evidencia fotográfica obligatoria para registrar un nacimiento.",
            )
        val evidencePhotoKey = AnimalPolicy.validateRequiredPhotoS3Key(rawEvidencePhotoKey, ranchId)
        SyncBirthPolicy.validateInitialRegistration(
            birthDate = payload.birthDate,
            today = LocalDate.now(clock),
            evidencePhotoKey = evidencePhotoKey,
        )

        val liveBornCount = payload.liveBornCount ?: payload.lambs.size
        SyncBirthPolicy.validateCounts(
            liveBornCount = liveBornCount,
            stillbornCount = payload.stillbornCount,
            lambsSize = payload.lambs.size,
        )

        val dam = validateParentsAndLockDam(ranchId, payload)
        val normalizedExternalSire = AnimalPolicy.normalizeOptionalText(
            payload.externalSireFolio,
            AnimalPolicy.MAX_OPTIONAL_CODE_LENGTH,
            "INVALID_EXTERNAL_SIRE_FOLIO",
            "externalSireFolio",
        )
        val parturitionType = SyncBirthPolicy.deduceParturitionType(liveBornCount + payload.stillbornCount)
        val lambRecords = buildLambRecords(ranchId, payload, normalizedExternalSire)
        val registeredByUserId = birthPersistencePort.findUserIdByUsername(actorUsername)
            ?: throw ResourceNotFoundException(
                code = "USER_NOT_FOUND",
                message = "No se encontró el usuario autenticado para registrar el parto.",
            )

        val transitionDamToLactating =
            liveBornCount > 0 && dam.status == AnimalStatus.ACTIVE && dam.reproductiveStatus != ReproductiveStatus.LACTATING

        birthPersistencePort.createBirth(
            SyncBirthRecord(
                id = birthId,
                ranchId = ranchId,
                damId = payload.damId,
                sireId = payload.sireId,
                externalSireFolio = normalizedExternalSire,
                birthDate = payload.birthDate,
                liveBornCount = liveBornCount,
                stillbornCount = payload.stillbornCount,
                parturitionType = parturitionType,
                conceptionMethod = payload.conceptionMethod,
                evidencePhotoS3Key = evidencePhotoKey,
                registeredByUserId = registeredByUserId,
                transitionDamToLactating = transitionDamToLactating,
                lambs = lambRecords,
                updatedAt = clock.instant(),
            ),
        )
    }

    private fun validateParentsAndLockDam(ranchId: UUID, payload: SyncBirthCreatePayload) =
        animalRepository.findByIdAndRanchIdForUpdate(payload.damId, ranchId)
            ?.also { dam ->
                if (dam.sex != Sex.FEMALE) {
                    throw DomainValidationException(
                        code = "INVALID_DAM_SEX",
                        message = "La madre debe ser un ejemplar hembra (FEMALE).",
                    )
                }
                if (dam.status == AnimalStatus.DECEASED) {
                    throw BusinessRuleViolationException(
                        code = "DAM_DECEASED",
                        message = "No se puede registrar un parto para una madre fallecida.",
                    )
                }
                if (payload.sireId != null) {
                    if (payload.sireId == payload.damId) {
                        throw DomainValidationException(
                            code = "INVALID_PEDIGREE",
                            message = "El padre y la madre no pueden ser el mismo ejemplar.",
                        )
                    }
                    val sire = animalRepository.findByIdAndRanchId(payload.sireId, ranchId)
                        ?: throw DomainValidationException(
                            code = "INVALID_SIRE",
                            message = "El padre especificado no existe en el rancho activo.",
                        )
                    if (sire.sex != Sex.MALE) {
                        throw DomainValidationException(
                            code = "INVALID_SIRE_SEX",
                            message = "El padre debe ser un ejemplar macho (MALE).",
                        )
                    }
                }
            }
            ?: throw DomainValidationException(
                code = "INVALID_DAM",
                message = "La madre especificada no existe en el rancho activo.",
            )

    private fun buildLambRecords(
        ranchId: UUID,
        payload: SyncBirthCreatePayload,
        normalizedExternalSire: String?,
    ): List<SyncBirthLambRecord> {
        val seenLambIds = mutableSetOf<UUID>()
        val seenFolios = mutableSetOf<String>()
        val seenChips = mutableSetOf<String>()
        val seenWeightIds = mutableSetOf<UUID>()

        return payload.lambs.map { lamb ->
            toLambRecord(ranchId, payload, normalizedExternalSire, lamb, seenLambIds, seenFolios, seenChips, seenWeightIds)
        }
    }

    private fun toLambRecord(
        ranchId: UUID,
        payload: SyncBirthCreatePayload,
        normalizedExternalSire: String?,
        lamb: SyncBirthLambPayload,
        seenLambIds: MutableSet<UUID>,
        seenFolios: MutableSet<String>,
        seenChips: MutableSet<String>,
        seenWeightIds: MutableSet<UUID>,
    ): SyncBirthLambRecord {
        val lambId = lamb.id ?: UUID.randomUUID()
        if (!seenLambIds.add(lambId) || animalRepository.existsById(lambId)) {
            throw BusinessConflictException(
                code = "ANIMAL_ID_ALREADY_EXISTS",
                message = "Ya existe un ejemplar registrado con el identificador proporcionado.",
            )
        }
        if (lambId == payload.damId || lambId == payload.sireId) {
            throw DomainValidationException(
                code = "INVALID_PEDIGREE",
                message = "Una cría no puede compartir identificador con su madre o padre.",
            )
        }

        val normalizedText = AnimalPolicy.normalizeTextFields(
            folioInterno = lamb.folioInterno,
            siniigaChip = lamb.siniigaChip,
            registroUno = lamb.registroUno,
            adn = lamb.adn,
            breed = lamb.breed,
            color = lamb.color,
            criador = lamb.criador,
            externalSireFolio = normalizedExternalSire,
            externalDamFolio = null,
        )

        if (!seenFolios.add(normalizedText.folioInterno) ||
            animalRepository.existsByRanchIdAndFolioInterno(ranchId, normalizedText.folioInterno)
        ) {
            throw BusinessConflictException(
                code = "FOLIO_ALREADY_EXISTS",
                message = "Ya existe un ejemplar con ese folio interno en el rancho activo.",
            )
        }

        if (normalizedText.siniigaChip != null &&
            (!seenChips.add(normalizedText.siniigaChip) ||
                animalRepository.existsByRanchIdAndSiniigaChip(ranchId, normalizedText.siniigaChip))
        ) {
            throw BusinessConflictException(
                code = "SINIIGA_CHIP_ALREADY_EXISTS",
                message = "Ya existe un ejemplar con ese chip SINIIGA en el rancho activo.",
            )
        }

        AnimalPolicy.validateSexAndStates(lamb.sex, lamb.lifeStage, lamb.reproductiveStatus)
        val lambPhotoKey = AnimalPolicy.validatePhotoS3Key(lamb.photoS3Key, ranchId)

        val weightId = lamb.birthWeightKg?.let { birthWeightKg ->
            val candidateWeightId = lamb.weightId ?: UUID.randomUUID()
            if (!seenWeightIds.add(candidateWeightId) || weightRepository.existsById(candidateWeightId)) {
                throw BusinessConflictException(
                    code = "WEIGHT_ID_ALREADY_EXISTS",
                    message = "Ya existe un pesaje registrado con el identificador proporcionado.",
                )
            }
            // Reuse WeightMeasurement domain validation (weight bounds & 2-decimal precision).
            WeightMeasurement(
                id = candidateWeightId,
                animalId = lambId,
                ranchId = ranchId,
                milestone = WeightMilestone.BIRTH,
                weightKg = birthWeightKg,
                scrotalCircumferenceCm = null,
                date = payload.birthDate,
            )
            candidateWeightId
        }

        return SyncBirthLambRecord(
            id = lambId,
            folioInterno = normalizedText.folioInterno,
            siniigaChip = normalizedText.siniigaChip,
            registroUno = normalizedText.registroUno,
            adn = normalizedText.adn,
            breed = normalizedText.breed,
            color = normalizedText.color,
            sex = lamb.sex,
            criador = normalizedText.criador,
            lifeStage = lamb.lifeStage,
            reproductiveStatus = lamb.reproductiveStatus,
            birthWeightKg = lamb.birthWeightKg,
            weightId = weightId,
            photoS3Key = lambPhotoKey,
        )
    }
}
