package br.com.jotta.core.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import br.com.jotta.core.data.local.entity.LocalProfileEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface LocalProfileDao {
    @Query("SELECT * FROM local_profile WHERE id = :id LIMIT 1")
    fun observe(id: String = LocalProfileEntity.LOCAL_PROFILE_ID): Flow<LocalProfileEntity?>

    @Query("SELECT * FROM local_profile WHERE id = :id LIMIT 1")
    suspend fun get(id: String = LocalProfileEntity.LOCAL_PROFILE_ID): LocalProfileEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(profile: LocalProfileEntity)
}
