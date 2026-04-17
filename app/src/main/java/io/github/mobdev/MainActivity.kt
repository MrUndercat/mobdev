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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.res.stringResource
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
            text = stringResource(id = R.string.contacts_title),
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
        Text(text = stringResource(id = R.string.contacts_permission_missing))
        Button(onClick = onRequestPermission) {
            Text(text = stringResource(id = R.string.contacts_permission_request))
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
            text = stringResource(id = R.string.contacts_empty),
            modifier = Modifier.padding(top = 20.dp)
        )
        return
    }

    Column(
        modifier = Modifier
            .padding(top = 12.dp)
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        contacts.forEach { contact ->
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
    val fallback = stringResource(id = R.string.contacts_not_set)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = contact.name)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(
                        id = R.string.contacts_phone_value,
                        contact.phone ?: fallback
                    )
                )
                Text(
                    text = stringResource(
                        id = R.string.contacts_email_value,
                        contact.email ?: fallback
                    )
                )
            }
        },
        confirmButton = {
            Button(onClick = onDismiss) {
                Text(text = stringResource(id = R.string.contacts_close))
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
