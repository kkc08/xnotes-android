package com.xnotes.feature.hourly.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "hourly_tags",
    foreignKeys = [ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["parentId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("parentId")],
)
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val colorHex: String,
    val locked: Boolean = false,
    val parentId: String? = null,
    val sortOrder: Int = 100,
)

@Entity(tableName = "hourly_days")
data class DayEntity(@PrimaryKey val date: String)

@Entity(
    tableName = "hourly_hours",
    primaryKeys = ["dayDate", "hour"],
    foreignKeys = [ForeignKey(entity = DayEntity::class, parentColumns = ["date"], childColumns = ["dayDate"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("dayDate")],
)
data class HourEntity(val dayDate: String, val hour: Int, val note: String = "")

@Entity(tableName = "hourly_plan_hours", primaryKeys = ["dayDate", "hour"])
data class PlanHourEntity(val dayDate: String, val hour: Int, val note: String = "")

@Entity(
    tableName = "hourly_plan_hour_tags",
    primaryKeys = ["dayDate", "hour", "tagId"],
    foreignKeys = [
        ForeignKey(entity = PlanHourEntity::class, parentColumns = ["dayDate", "hour"], childColumns = ["dayDate", "hour"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tagId"), Index(value = ["dayDate", "hour"])],
)
data class PlanHourTagCrossRef(val dayDate: String, val hour: Int, val tagId: String)

@Entity(
    tableName = "hourly_hour_tags",
    primaryKeys = ["dayDate", "hour", "tagId"],
    foreignKeys = [
        ForeignKey(entity = HourEntity::class, parentColumns = ["dayDate", "hour"], childColumns = ["dayDate", "hour"], onDelete = ForeignKey.CASCADE),
        ForeignKey(entity = TagEntity::class, parentColumns = ["id"], childColumns = ["tagId"], onDelete = ForeignKey.CASCADE),
    ],
    indices = [Index("tagId"), Index(value = ["dayDate", "hour"])],
)
data class HourTagCrossRef(val dayDate: String, val hour: Int, val tagId: String)

data class HourlyEntryRecord(val dayDate: String, val hour: Int, val note: String, val tagId: String?)
data class TrendCount(val date: String, val tagId: String, val count: Int)
data class DayLoggedCount(val date: String, val count: Int)

@Dao
interface TagDao {
    @Query("SELECT * FROM hourly_tags ORDER BY sortOrder, name") fun observeAll(): Flow<List<TagEntity>>
    @Query("SELECT * FROM hourly_tags ORDER BY sortOrder, name") suspend fun getAll(): List<TagEntity>
    @Query("SELECT * FROM hourly_tags WHERE id=:id") suspend fun getById(id: String): TagEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTags(tags: List<TagEntity>)
    @Insert(onConflict = OnConflictStrategy.ABORT) suspend fun insertTag(tag: TagEntity)
    @Query("DELETE FROM hourly_tags WHERE id=:id AND locked=0") suspend fun deleteTag(id: String): Int
    @Query("DELETE FROM hourly_tags WHERE id=:id AND parentId=:parentId") suspend fun deleteSubtag(parentId: String, id: String): Int
}

@Dao
interface DayDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun ensureDay(day: DayEntity)
    @Query("SELECT * FROM hourly_hours WHERE dayDate=:date ORDER BY hour") fun observeHours(date: String): Flow<List<HourEntity>>
    @Query("SELECT h.dayDate AS dayDate, h.hour AS hour, h.note AS note, x.tagId AS tagId FROM hourly_hours h LEFT JOIN hourly_hour_tags x ON h.dayDate=x.dayDate AND h.hour=x.hour WHERE h.dayDate=:date ORDER BY h.hour")
    fun observeEntries(date: String): Flow<List<HourlyEntryRecord>>
    @Query("SELECT h.dayDate AS dayDate, h.hour AS hour, h.note AS note, x.tagId AS tagId FROM hourly_hours h LEFT JOIN hourly_hour_tags x ON h.dayDate=x.dayDate AND h.hour=x.hour WHERE h.dayDate=:date ORDER BY h.hour")
    suspend fun getEntries(date: String): List<HourlyEntryRecord>
    @Query("SELECT h.dayDate AS dayDate, h.hour AS hour, h.note AS note, x.tagId AS tagId FROM hourly_plan_hours h LEFT JOIN hourly_plan_hour_tags x ON h.dayDate=x.dayDate AND h.hour=x.hour WHERE h.dayDate=:date ORDER BY h.hour")
    fun observePlanEntries(date: String): Flow<List<HourlyEntryRecord>>
    @Query("SELECT dayDate, hour, tagId FROM hourly_plan_hour_tags WHERE dayDate BETWEEN :from AND :to ORDER BY dayDate, hour, tagId")
    fun observePlanTagsBetween(from: String, to: String): Flow<List<PlanHourTagCrossRef>>
    @Query("SELECT dayDate, hour, tagId FROM hourly_hour_tags WHERE dayDate BETWEEN :from AND :to ORDER BY dayDate, hour, tagId")
    fun observeTrendTagsBetween(from: String, to: String): Flow<List<HourTagCrossRef>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertHour(hour: HourEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun ensureHour(hour: HourEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPlanHour(hour: PlanHourEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertPlanHours(hours: List<PlanHourEntity>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun ensurePlanHour(hour: PlanHourEntity)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addPlanTags(refs: List<PlanHourTagCrossRef>)
    @Query("SELECT * FROM hourly_plan_hours WHERE dayDate=:date ORDER BY hour") suspend fun getPlanHours(date: String): List<PlanHourEntity>
    @Query("SELECT * FROM hourly_plan_hour_tags WHERE dayDate=:date ORDER BY hour, tagId") suspend fun getPlanTags(date: String): List<PlanHourTagCrossRef>
    @Query("DELETE FROM hourly_plan_hours WHERE dayDate=:date") suspend fun clearPlan(date: String)
    @Transaction suspend fun replacePlan(date: String, hours: List<PlanHourEntity>, refs: List<PlanHourTagCrossRef>) {
        clearPlan(date)
        if (hours.isNotEmpty()) upsertPlanHours(hours)
        if (refs.isNotEmpty()) addPlanTags(refs)
    }
    @Query("SELECT tagId FROM hourly_hour_tags WHERE dayDate=:date AND hour=:hour") suspend fun tagIds(date: String, hour: Int): List<String>
    @Query("SELECT tagId FROM hourly_plan_hour_tags WHERE dayDate=:date AND hour=:hour") suspend fun planTagIds(date: String, hour: Int): List<String>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addTag(ref: HourTagCrossRef)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addPlanTag(ref: PlanHourTagCrossRef)
    @Query("DELETE FROM hourly_hour_tags WHERE dayDate=:date AND hour=:hour AND tagId=:tagId") suspend fun removeTag(date: String, hour: Int, tagId: String)
    @Query("DELETE FROM hourly_plan_hour_tags WHERE dayDate=:date AND hour=:hour AND tagId=:tagId") suspend fun removePlanTag(date: String, hour: Int, tagId: String)
    @Query("DELETE FROM hourly_hour_tags WHERE dayDate=:date AND hour=:hour") suspend fun clearHourTags(date: String, hour: Int)
    @Query("DELETE FROM hourly_plan_hour_tags WHERE dayDate=:date AND hour=:hour") suspend fun clearPlanHourTags(date: String, hour: Int)
    @Query("SELECT d.date AS date, x.tagId AS tagId, COUNT(*) AS count FROM hourly_hour_tags x JOIN hourly_days d ON d.date=x.dayDate WHERE d.date BETWEEN :from AND :to GROUP BY d.date, x.tagId")
    fun observeCounts(from: String, to: String): Flow<List<TrendCount>>
    @Query("SELECT dayDate AS date, COUNT(DISTINCT hour) AS count FROM hourly_hour_tags WHERE dayDate BETWEEN :from AND :to GROUP BY dayDate")
    fun observeLoggedHourCounts(from: String, to: String): Flow<List<DayLoggedCount>>
}

@Database(
    entities = [TagEntity::class, DayEntity::class, HourEntity::class, HourTagCrossRef::class, PlanHourEntity::class, PlanHourTagCrossRef::class],
    version = 2,
    exportSchema = true,
)
abstract class HourlyDatabase : RoomDatabase() {
    abstract fun tagDao(): TagDao
    abstract fun dayDao(): DayDao

    companion object {
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `hourly_plan_hours` (`dayDate` TEXT NOT NULL, `hour` INTEGER NOT NULL, `note` TEXT NOT NULL, PRIMARY KEY(`dayDate`, `hour`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `hourly_plan_hour_tags` (`dayDate` TEXT NOT NULL, `hour` INTEGER NOT NULL, `tagId` TEXT NOT NULL, PRIMARY KEY(`dayDate`, `hour`, `tagId`), FOREIGN KEY(`dayDate`, `hour`) REFERENCES `hourly_plan_hours`(`dayDate`, `hour`) ON UPDATE NO ACTION ON DELETE CASCADE, FOREIGN KEY(`tagId`) REFERENCES `hourly_tags`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_hourly_plan_hour_tags_tagId` ON `hourly_plan_hour_tags` (`tagId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_hourly_plan_hour_tags_dayDate_hour` ON `hourly_plan_hour_tags` (`dayDate`, `hour`)")
            }
        }

        @Volatile private var instance: HourlyDatabase? = null
        fun get(context: Context): HourlyDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, HourlyDatabase::class.java, "hourly-calendar.db")
                .addMigrations(MIGRATION_1_2)
                .build().also { instance = it }
        }
    }
}
