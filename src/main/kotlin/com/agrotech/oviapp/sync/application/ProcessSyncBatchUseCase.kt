package com.agrotech.oviapp.sync.application

import com.agrotech.oviapp.animals.application.CreateAnimalCommand
import com.agrotech.oviapp.animals.application.CreateAnimalUseCase
import com.agrotech.oviapp.animals.application.UpdateAnimalCommand
import com.agrotech.oviapp.animals.application.UpdateAnimalUseCase
import com.agrotech.oviapp.domain.exception.BusinessRuleViolationException
import com.agrotech.oviapp.domain.exception.DomainException
import com.agrotech.oviapp.domain.exception.DomainValidationException
import com.agrotech.oviapp.domain.exception.ForbiddenAccessException
import com.agrotech.oviapp.sync.domain.DuplicateMutationException
import com.agrotech.oviapp.sync.domain.ProcessedMutationPort
import com.agrotech.oviapp.sync.domain.SyncAnimalCreatePayload
import com.agrotech.oviapp.sync.domain.SyncAnimalUpdatePayload
import com.agrotech.oviapp.sync.domain.SyncBatchCommand
import com.agrotech.oviapp.sync.domain.SyncBatchMutation
import com.agrotech.oviapp.sync.domain.SyncBatchResult
import com.agrotech.oviapp.sync.domain.SyncBatchResultItem
import com.agrotech.oviapp.sync.domain.SyncEntityType
import com.agrotech.oviapp.sync.domain.SyncMutationStatus
import com.agrotech.oviapp.sync.domain.SyncOperation
import com.agrotech.oviapp.sync.domain.SyncPayloadParserPort
import com.agrotech.oviapp.sync.domain.SyncTransactionPort
import com.agrotech.oviapp.sync.domain.SyncWeaningCreatePayload
import com.agrotech.oviapp.sync.domain.SyncWeightCreatePayload
import com.agrotech.oviapp.weights.application.ConfirmWeaningCommand
import com.agrotech.oviapp.weights.application.ConfirmWeaningUseCase
import com.agrotech.oviapp.weights.application.RegisterWeightCommand
import com.agrotech.oviapp.weights.application.RegisterWeightUseCase
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.util.UUID

@Service
class ProcessSyncBatchUseCase(
    private val processedMutationPort: ProcessedMutationPort,
    private val payloadParser: SyncPayloadParserPort,
    private val transactionPort: SyncTransactionPort,
    private val createAnimalUseCase: CreateAnimalUseCase,
    private val updateAnimalUseCase: UpdateAnimalUseCase,
    private val registerWeightUseCase: RegisterWeightUseCase,
    private val confirmWeaningUseCase: ConfirmWeaningUseCase,
    private val registerSyncBirthUseCase: RegisterSyncBirthUseCase,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(ProcessSyncBatchUseCase::class.java)

    fun execute(command: SyncBatchCommand): SyncBatchResult {
        val results = command.mutations.map { mutation ->
            processSingleMutation(command, mutation)
        }
        return SyncBatchResult(
            ranchId = command.ranchId,
            processedCount = results.size,
            appliedCount = results.count { it.status == SyncMutationStatus.APPLIED },
            alreadyProcessedCount = results.count { it.status == SyncMutationStatus.ALREADY_PROCESSED },
            rejectedCount = results.count { it.status == SyncMutationStatus.REJECTED },
            results = results,
        )
    }

    private fun processSingleMutation(
        command: SyncBatchCommand,
        mutation: SyncBatchMutation,
    ): SyncBatchResultItem =
        try {
            // Let DomainException / DuplicateMutationException escape executeInNewTransaction so the inner
            // transaction rolls back cleanly before converting the error into a per-item status.
            val status = transactionPort.executeInNewTransaction {
                val recordedRanchId = processedMutationPort.findRanchIdByMutationId(mutation.mutationId)
                if (recordedRanchId != null) {
                    if (recordedRanchId == command.ranchId) {
                        return@executeInNewTransaction SyncMutationStatus.ALREADY_PROCESSED
                    }
                    throw ForbiddenAccessException(
                        code = "MUTATION_RANCH_CONFLICT",
                        message = "El identificador de mutación pertenece a otro rancho.",
                    )
                }

                // Claim the mutation ID before domain writes so a concurrent duplicate fails on the PK
                // constraint (ALREADY_PROCESSED) instead of hitting domain duplicate checks (REJECTED).
                // If applyMutation throws, the inner transaction rolls back the claim so retries stay possible.
                processedMutationPort.recordProcessed(mutation.mutationId, command.ranchId, clock.instant())
                applyMutation(command, mutation)
                SyncMutationStatus.APPLIED
            }
            SyncBatchResultItem(
                mutationId = mutation.mutationId,
                entityType = mutation.entityType,
                operation = mutation.operation,
                status = status,
            )
        } catch (ex: DuplicateMutationException) {
            val recordedRanchId = processedMutationPort.findRanchIdByMutationId(mutation.mutationId)
            if (recordedRanchId == command.ranchId) {
                SyncBatchResultItem(
                    mutationId = mutation.mutationId,
                    entityType = mutation.entityType,
                    operation = mutation.operation,
                    status = SyncMutationStatus.ALREADY_PROCESSED,
                )
            } else {
                SyncBatchResultItem(
                    mutationId = mutation.mutationId,
                    entityType = mutation.entityType,
                    operation = mutation.operation,
                    status = SyncMutationStatus.REJECTED,
                    errorCode = "MUTATION_RANCH_CONFLICT",
                    errorMessage = "El identificador de mutación pertenece a otro rancho.",
                )
            }
        } catch (ex: DomainException) {
            log.info(
                "Sync mutation rejected mutationId={} ranchId={} entity={} op={} code={}",
                mutation.mutationId,
                command.ranchId,
                mutation.entityType,
                mutation.operation,
                ex.code,
            )
            SyncBatchResultItem(
                mutationId = mutation.mutationId,
                entityType = mutation.entityType,
                operation = mutation.operation,
                status = SyncMutationStatus.REJECTED,
                errorCode = ex.code,
                errorMessage = ex.message,
            )
        }

    private fun applyMutation(
        command: SyncBatchCommand,
        mutation: SyncBatchMutation,
    ) {
        when (mutation.entityType to mutation.operation) {
            SyncEntityType.ANIMAL to SyncOperation.CREATE -> {
                val payload = payloadParser.parseAnimalCreate(mutation.payloadJson)
                createAnimalUseCase.execute(payload.toCommand(command.ranchId))
            }
            SyncEntityType.ANIMAL to SyncOperation.UPDATE -> {
                if (!command.canEditAnimals) {
                    throw ForbiddenAccessException(
                        code = "INSUFFICIENT_PERMISSION",
                        message = "No cuenta con el permiso 'edicion' para actualizar ejemplares en el rancho activo.",
                    )
                }
                val payload = payloadParser.parseAnimalUpdate(mutation.payloadJson)
                updateAnimalUseCase.execute(payload.toCommand(command.ranchId))
            }
            SyncEntityType.BIRTH_EVENT to SyncOperation.CREATE -> {
                val payload = payloadParser.parseBirthCreate(mutation.payloadJson)
                registerSyncBirthUseCase.execute(command.ranchId, command.actorUsername, payload)
            }
            SyncEntityType.BIRTH_EVENT to SyncOperation.UPDATE -> {
                throw BusinessRuleViolationException(
                    code = "BIRTH_IMMUTABLE",
                    message = "Los nacimientos guardados no pueden editarse desde sincronización; utilice la bandeja de auditoría.",
                )
            }
            SyncEntityType.WEIGHT_MEASUREMENT to SyncOperation.CREATE -> {
                val payload = payloadParser.parseWeightCreate(mutation.payloadJson)
                registerWeightUseCase.execute(payload.toCommand(command.ranchId))
            }
            SyncEntityType.WEANING to SyncOperation.CREATE -> {
                val payload = payloadParser.parseWeaningCreate(mutation.payloadJson)
                confirmWeaningUseCase.execute(payload.toCommand(command.ranchId))
            }
            else -> throw DomainValidationException(
                code = "UNSUPPORTED_SYNC_OPERATION",
                message = "Operación de sincronización no soportada: ${mutation.entityType}/${mutation.operation}.",
            )
        }
    }

    private fun SyncAnimalCreatePayload.toCommand(ranchId: UUID) = CreateAnimalCommand(
        id = id,
        ranchId = ranchId,
        folioInterno = folioInterno,
        siniigaChip = siniigaChip,
        registroUno = registroUno,
        adn = adn,
        breed = breed,
        color = color,
        sex = sex,
        birthDate = birthDate,
        weaningDate = weaningDate,
        entryReason = entryReason,
        criador = criador,
        parturitionType = parturitionType,
        conceptionMethod = conceptionMethod,
        sireId = sireId,
        damId = damId,
        externalSireFolio = externalSireFolio,
        externalDamFolio = externalDamFolio,
        lifeStage = lifeStage,
        reproductiveStatus = reproductiveStatus,
        status = status,
        mortalityDate = mortalityDate,
        mortalityCause = mortalityCause,
        lifeStageAtDeath = lifeStageAtDeath,
        photoS3Key = photoS3Key,
    )

    private fun SyncAnimalUpdatePayload.toCommand(ranchId: UUID) = UpdateAnimalCommand(
        animalId = animalId,
        ranchId = ranchId,
        folioInterno = folioInterno,
        siniigaChip = siniigaChip,
        registroUno = registroUno,
        adn = adn,
        breed = breed,
        color = color,
        sex = sex,
        birthDate = birthDate,
        weaningDate = weaningDate,
        entryReason = entryReason,
        criador = criador,
        parturitionType = parturitionType,
        conceptionMethod = conceptionMethod,
        sireId = sireId,
        damId = damId,
        externalSireFolio = externalSireFolio,
        externalDamFolio = externalDamFolio,
        lifeStage = lifeStage,
        reproductiveStatus = reproductiveStatus,
        status = status,
        mortalityDate = mortalityDate,
        mortalityCause = mortalityCause,
        lifeStageAtDeath = lifeStageAtDeath,
        photoS3Key = photoS3Key,
    )

    private fun SyncWeightCreatePayload.toCommand(ranchId: UUID) = RegisterWeightCommand(
        id = id,
        ranchId = ranchId,
        animalId = animalId,
        milestone = milestone,
        weightKg = weightKg,
        scrotalCircumferenceCm = scrotalCircumferenceCm,
        date = date,
    )

    private fun SyncWeaningCreatePayload.toCommand(ranchId: UUID) = ConfirmWeaningCommand(
        ranchId = ranchId,
        animalId = animalId,
        weaningDate = weaningDate,
        weaningWeightKg = weaningWeightKg,
        destination = destination,
        scrotalCircumferenceCm = scrotalCircumferenceCm,
        weightId = weightId,
    )
}
