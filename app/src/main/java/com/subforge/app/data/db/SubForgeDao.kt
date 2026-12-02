package com.subforge.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SubForgeDao {

    // Projects
    @Query("SELECT * FROM projects ORDER BY updatedAtMs DESC")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    fun observeProject(projectId: Long): Flow<ProjectEntity?>

    @Query("SELECT * FROM projects WHERE id = :projectId")
    suspend fun getProject(projectId: Long): ProjectEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProject(project: ProjectEntity): Long

    @Update
    suspend fun updateProject(project: ProjectEntity)

    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun deleteProject(projectId: Long)

    // Subtitle Cues
    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY startMs ASC, cueIndex ASC")
    fun observeCues(projectId: Long): Flow<List<CueEntity>>

    @Query("SELECT * FROM subtitle_cues WHERE projectId = :projectId ORDER BY startMs ASC, cueIndex ASC")
    suspend fun getCues(projectId: Long): List<CueEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCues(cues: List<CueEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCue(cue: CueEntity): Long

    @Update
    suspend fun updateCue(cue: CueEntity)

    @Query("UPDATE subtitle_cues SET translatedText = :translatedText WHERE id = :cueId")
    suspend fun updateCueTranslation(cueId: Long, translatedText: String)

    @Query("DELETE FROM subtitle_cues WHERE id = :cueId")
    suspend fun deleteCue(cueId: Long)

    @Query("DELETE FROM subtitle_cues WHERE projectId = :projectId")
    suspend fun deleteAllCuesForProject(projectId: Long)

    @Transaction
    suspend fun replaceProjectCues(projectId: Long, cues: List<CueEntity>) {
        deleteAllCuesForProject(projectId)
        insertCues(cues.mapIndexed { idx, cue -> cue.copy(id = 0L, projectId = projectId, cueIndex = idx + 1) })
    }

    // Custom imported models (GGUF / ONNX)
    @Query("SELECT * FROM custom_models ORDER BY importedAtMs DESC")
    fun observeCustomModels(): Flow<List<CustomModelEntity>>

    @Query("SELECT * FROM custom_models")
    suspend fun getCustomModels(): List<CustomModelEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertCustomModel(model: CustomModelEntity)

    @Query("DELETE FROM custom_models WHERE id = :modelId")
    suspend fun deleteCustomModel(modelId: String)
}
