package com.kayai.assistant.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update

/** One user skill. Auto-generated ids mean saving a new skill can never overwrite an older row. */
@Entity(tableName = "kaya_skills")
data class KayaSkillEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val description: String,
    val instructions: String,
    val enabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)

@Dao
interface KayaSkillDao {
    @Query("SELECT * FROM kaya_skills ORDER BY name COLLATE NOCASE ASC, id ASC")
    fun getAll(): List<KayaSkillEntity>

    @Query("SELECT * FROM kaya_skills WHERE id = :id LIMIT 1")
    fun findById(id: Long): KayaSkillEntity?

    @Query("SELECT * FROM kaya_skills WHERE lower(trim(name)) = lower(trim(:name)) ORDER BY id ASC")
    fun findByName(name: String): List<KayaSkillEntity>

    @Insert
    fun insert(skill: KayaSkillEntity): Long

    @Update
    fun update(skill: KayaSkillEntity): Int

    @Delete
    fun delete(skill: KayaSkillEntity): Int

    @Query("DELETE FROM kaya_skills WHERE id = :id")
    fun deleteById(id: Long): Int
}

@Database(entities = [KayaSkillEntity::class], version = 1, exportSchema = false)
abstract class KayaSkillDatabase : RoomDatabase() {
    abstract fun skillDao(): KayaSkillDao

    companion object {
        @Volatile
        private var instance: KayaSkillDatabase? = null

        fun get(context: Context): KayaSkillDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    KayaSkillDatabase::class.java,
                    "kaya_skills.db",
                )
                    // No allowMainThreadQueries: LocalSkills hops every DAO call to Dispatchers.IO,
                    // and UI callers load/mutate skills from IO coroutines.
                    .build()
                    .also { instance = it }
            }
    }
}
