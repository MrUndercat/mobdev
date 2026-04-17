package io.github.mobdev

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

data class ContactEntry(
    val id: Long,
    val name: String,
    val phone: String?,
    val email: String?
)

private object UiText {
    const val title = "Contacts"
    const val permissionMissing = "Contacts permission is not granted. Grant permission to display contacts."
    const val permissionRequest = "Grant contacts permission"
    const val contactsEmpty = "No contacts found."
    const val notSet = "Not specified"
    const val close = "Close"
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    ContactsScreen()
                }
            }
        }
    }
}

@Composable
private fun ContactsScreen() {
    val context = LocalContext.current
    var contacts by remember { mutableStateOf(emptyList<ContactEntry>()) }
    var selectedContact by remember { mutableStateOf<ContactEntry?>(null) }
    var hasPermission by remember {
        mutableStateOf(context.hasContactsPermission())
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    LaunchedEffect(hasPermission) {
        if (hasPermission) {
            contacts = context.fetchAllContacts()
        } else {
            contacts = emptyList()
            permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Text(
            text = UiText.title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(top = 4.dp)
        )

        if (!hasPermission) {
            PermissionDeniedContent(
                onRequestPermission = {
                    permissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                }
            )
        } else {
            ContactsList(
                contacts = contacts,
                onContactClick = { selectedContact = it }
            )
        }
    }

    selectedContact?.let { contact ->
        ContactDetailsDialog(
            contact = contact,
            onDismiss = { selectedContact = null }
        )
    }
}

@Composable
private fun PermissionDeniedContent(
    onRequestPermission: () -> Unit
) {
    Column(
        modifier = Modifier.padding(top = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(text = UiText.permissionMissing)
        Button(onClick = onRequestPermission) {
            Text(text = UiText.permissionRequest)
        }
    }
}

@Composable
private fun ContactsList(
    contacts: List<ContactEntry>,
    onContactClick: (ContactEntry) -> Unit
) {
    if (contacts.isEmpty()) {
        Text(
            text = UiText.contactsEmpty,
            modifier = Modifier.padding(top = 20.dp)
        )
        return
    }

    LazyColumn(
        modifier = Modifier
            .padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(items = contacts, key = { it.id }) { contact ->
            Text(
                text = contact.name,
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outline,
                        shape = RectangleShape
                    )
                    .clickable { onContactClick(contact) }
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun ContactDetailsDialog(
    contact: ContactEntry,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = contact.name)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Phone: ${contact.phone ?: UiText.notSet}"
                )
                Text(
                    text = "Email: ${contact.email ?: UiText.notSet}"
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(text = UiText.close)
            }
        }
    )
}

private fun Context.hasContactsPermission(): Boolean {
    return ContextCompat.checkSelfPermission(
        this,
        Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED
}

private fun Context.fetchAllContacts(): List<ContactEntry> {
    val contactsById = linkedMapOf<Long, ContactEntry>()
    val resolver = contentResolver

    resolver.query(
        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
        arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        ),
        null,
        null,
        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
        val nameColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
        val phoneColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)

        while (cursor.moveToNext()) {
            val id = cursor.getLong(idColumn)
            if (contactsById.containsKey(id)) {
                continue
            }

            val name = cursor.getString(nameColumn) ?: ""
            val phone = cursor.getString(phoneColumn)

            contactsById[id] = ContactEntry(
                id = id,
                name = name,
                phone = phone,
                email = null
            )
        }
    }

    if (contactsById.isEmpty()) {
        return emptyList()
    }

    resolver.query(
        ContactsContract.CommonDataKinds.Email.CONTENT_URI,
        arrayOf(
            ContactsContract.CommonDataKinds.Email.CONTACT_ID,
            ContactsContract.CommonDataKinds.Email.ADDRESS
        ),
        null,
        null,
        null
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.CONTACT_ID)
        val emailColumn = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Email.ADDRESS)

        while (cursor.moveToNext()) {
            val contactId = cursor.getLong(idColumn)
            val email = cursor.getString(emailColumn)

            val existing = contactsById[contactId] ?: continue
            if (existing.email == null) {
                contactsById[contactId] = existing.copy(email = email)
            }
        }
    }

    return contactsById.values.toList()
}
