# Customer cleaning lists

Admins and cleaning managers maintain a reusable room-by-room list for each cleaning customer. Assigned staff can create a visit and save individual checkmarks. Customers can read their own visit progress. Each started visit keeps a snapshot of its tasks and care notes; later template edits apply to future visits.

Hibernate creates the cleaning list and visit checklist tables during the normal schema update. Deploy the backend before the frontend so the new customer tab has its API available.

## Private document import

Customer instructions belong in the private database or a private runtime file. Do not commit customer documents, home details, health notes or a production import file to this public repository or include them in a published image. Test resources contain fictional examples only.

Set `CLEANING_LIST_TEMPLATES_FILE` to an absolute JSON file path accessible to the application. Mount that file read-only in the running container, for example at `/run/morgendagens/cleaning-list-templates.json`. Keep the original file outside the repository and restrict its permissions. When the setting is absent, the app starts normally and managers can create lists manually.

The JSON file contains an array of document sections:

```json
[
  {
    "key": "example",
    "customerName": "Example",
    "title": "Example cleaning list",
    "notes": "Use a soft cloth",
    "sections": [
      { "title": "Entrance", "tasks": ["Dust shelves", "Vacuum"] }
    ]
  }
]
```

After customer synchronization at startup, the importer links a section only when exactly one cleaning customer has the matching normalized first name. Missing or ambiguous matches are skipped. Existing customer lists and visit progress are preserved. Admins and cleaning managers can also load a private document section into a chosen customer's draft and save it explicitly.

## API and access

- `GET /api/cleaning-list/customers` lists customers visible to the current account.
- `GET /api/cleaning-list/templates` exposes private import sections to admins and cleaning managers.
- `GET` and `PUT /api/cleaning-list/{economic|client}/{id}` read or update a customer's list. Updates require its current version.
- `GET /api/cleaning-list/{type}/{id}/visits` lists accessible customer visits.
- `GET /api/cleaning-list/{type}/{id}/visits/{visitId}` reads that visit's checklist.
- `POST /api/cleaning-list/{type}/{id}/visits/{visitId}/start` creates a fresh snapshot once.
- `PATCH /api/cleaning-list/{type}/{id}/visits/{visitId}/tasks/{taskId}` saves a single `{"completed": true}` or `{"completed": false}` value. Only assigned staff and managers/admins can change progress, and cancelled or vacation visits cannot be completed.

All responses use private, non-cacheable headers. Lists have a unique customer reference, and checklist task IDs are checked against both the customer and the visit.
