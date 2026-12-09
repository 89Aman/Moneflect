package com.moneflect.part2.reconciliation.categorization

import com.moneflect.part2.contracts.model.Category

/**
 * Default system categories defined in Product Plan Section 05.
 */
object DefaultCategories {
    val all: List<Category> = listOf(
        Category(id = "cat_shopping", name = "Shopping", isSystem = true),
        Category(id = "cat_food_dining", name = "Food & Dining", isSystem = true),
        Category(id = "cat_groceries", name = "Groceries", isSystem = true),
        Category(id = "cat_transport", name = "Transport", isSystem = true),
        Category(id = "cat_entertainment", name = "Entertainment", isSystem = true),
        Category(id = "cat_bills_utilities", name = "Bills & Utilities", isSystem = true),
        Category(id = "cat_healthcare", name = "Healthcare", isSystem = true),
        Category(id = "cat_education", name = "Education", isSystem = true),
        Category(id = "cat_travel", name = "Travel", isSystem = true),
        Category(id = "cat_cash", name = "Cash", isSystem = true),
        Category(id = "cat_fees", name = "Fees", isSystem = true),
        Category(id = "cat_other", name = "Other", isSystem = true),
    )
}
