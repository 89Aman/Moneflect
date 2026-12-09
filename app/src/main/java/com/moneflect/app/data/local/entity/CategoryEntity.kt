package com.moneflect.app.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "categories",
    foreignKeys = [
        ForeignKey(
            entity = CategoryEntity::class,
            parentColumns = ["id"],
            childColumns = ["parent_category_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["parent_category_id"]),
        Index(value = ["is_system"]),
        Index(value = ["sort_order"])
    ]
)
data class CategoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "parent_category_id")
    val parentCategoryId: String? = null,
    @ColumnInfo(name = "icon_key")
    val iconKey: String,
    @ColumnInfo(name = "color_hex")
    val colorHex: String? = null,
    @ColumnInfo(name = "is_system")
    val isSystem: Boolean = false,
    @ColumnInfo(name = "is_income_category")
    val isIncomeCategory: Boolean = false,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

object DefaultCategories {
    const val SHOPPING = "cat_shopping"
    const val FOOD_DINING = "cat_food_dining"
    const val GROCERIES = "cat_groceries"
    const val TRANSPORT = "cat_transport"
    const val ENTERTAINMENT = "cat_entertainment"
    const val BILLS_UTILITIES = "cat_bills_utilities"
    const val HEALTHCARE = "cat_healthcare"
    const val EDUCATION = "cat_education"
    const val TRAVEL = "cat_travel"
    const val CASH = "cat_cash"
    const val FEES = "cat_fees"
    const val OTHER = "cat_other"
    const val SALARY = "cat_salary"
    const val INTEREST_INCOME = "cat_interest_income"
    const val TRANSFERS = "cat_transfers"

    fun seedList(nowMillis: Long = System.currentTimeMillis()): List<CategoryEntity> = listOf(
        CategoryEntity(SHOPPING, "Shopping", null, "shopping_bag", "#244A35", true, false, 1, nowMillis),
        CategoryEntity(FOOD_DINING, "Food & Dining", null, "restaurant", "#3B6B4F", true, false, 2, nowMillis),
        CategoryEntity(GROCERIES, "Groceries", null, "local_grocery_store", "#4E7F61", true, false, 3, nowMillis),
        CategoryEntity(TRANSPORT, "Transport", null, "directions_car", "#5E8E71", true, false, 4, nowMillis),
        CategoryEntity(ENTERTAINMENT, "Entertainment", null, "movie", "#6F9E82", true, false, 5, nowMillis),
        CategoryEntity(BILLS_UTILITIES, "Bills & Utilities", null, "receipt_long", "#2F5B42", true, false, 6, nowMillis),
        CategoryEntity(HEALTHCARE, "Healthcare", null, "medical_services", "#7BAE8E", true, false, 7, nowMillis),
        CategoryEntity(EDUCATION, "Education", null, "school", "#466E56", true, false, 8, nowMillis),
        CategoryEntity(TRAVEL, "Travel", null, "flight", "#527C63", true, false, 9, nowMillis),
        CategoryEntity(CASH, "Cash", null, "payments", "#8EB89D", true, false, 10, nowMillis),
        CategoryEntity(FEES, "Fees", null, "account_balance", "#8B5E3C", true, false, 11, nowMillis),
        CategoryEntity(OTHER, "Other", null, "category", "#7E8B82", true, false, 12, nowMillis),
        CategoryEntity(SALARY, "Salary", null, "work", "#1E6B43", true, true, 13, nowMillis),
        CategoryEntity(INTEREST_INCOME, "Interest Income", null, "savings", "#2D7A52", true, true, 14, nowMillis),
        CategoryEntity(TRANSFERS, "Transfers", null, "swap_horiz", "#6B7C71", true, false, 15, nowMillis)
    )
}
