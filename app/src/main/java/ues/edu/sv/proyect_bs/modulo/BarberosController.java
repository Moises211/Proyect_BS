package ues.edu.sv.proyect_bs;

import android.graphics.Color;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.AdapterView;
import android.widget.Toast;

import com.google.android.material.switchmaterial.SwitchMaterial;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.Barberos;
import ues.edu.sv.proyect_bs.modelos.CategoriaServicio;
import ues.edu.sv.proyect_bs.modelos.Persona;

final class BarberosController implements AdminViewController {
    private final MainActivity host;
    private final AppDB database;
    private final AuthApiClient apiClient = new AuthApiClient();
    private final SincronizacionLocal sincronizacionLocal;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<BarberRow> rows = new ArrayList<>();
    private String searchText = "";
    private int statusFilter;

    BarberosController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
        sincronizacionLocal = new SincronizacionLocal(host);
    }

    @Override
    public void configure() {
        host.findViewById(R.id.toolbar_barbers).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_personal_turnos));
        host.configureSpinner(R.id.barbers_status_spinner, Color.DKGRAY,
                "Todos", "Activos", "Inactivos");
        ((android.widget.Spinner) host.findViewById(R.id.barbers_status_spinner))
                .setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(AdapterView<?> parent, View view,
                            int position, long id) {
                        statusFilter = position;
                        render();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {
                    }
                });
        host.findViewById(R.id.action_add_barber).setOnClickListener(v ->
                openBarberForm(null));
        EditText search = findSearchInput();
        if (search != null) {
            search.addTextChangedListener(new android.text.TextWatcher() {
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                public void onTextChanged(CharSequence s, int start, int before, int count) {
                    searchText = s.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }

                public void afterTextChanged(android.text.Editable s) {
                }
            });
        }
        loadBarbers();
    }

    private EditText findSearchInput() {
        View field = host.findViewById(R.id.admin_search_field);
        return findEditText(field);
    }

    private EditText findEditText(View view) {
        if (view instanceof EditText) {
            return (EditText) view;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText result = findEditText(group.getChildAt(index));
                if (result != null) {
                    return result;
                }
            }
        }
        return null;
    }

    private void loadBarbers() {
        executor.execute(() -> {
            List<Barberos> barbers = database.barberosDAO().obtenerTodos();
            List<BarberRow> loaded = new ArrayList<>();
            for (Barberos barber : barbers) {
                Persona person = barber.idpersona == null
                        ? null : database.personaDAO().obtenerPorId(barber.idpersona);
                CategoriaServicio category = barber.especialidad == null
                        ? null : database.categoriaServicioDAO().obtenerPorId(barber.especialidad);
                loaded.add(new BarberRow(barber, person, category));
            }
            host.runOnUiThread(() -> {
                rows.clear();
                rows.addAll(loaded);
                render();
            });
        });
    }

    private void render() {
        int activeCount = 0;
        for (BarberRow row : rows) {
            if (Boolean.TRUE.equals(row.barber.estado)) {
                activeCount++;
            }
        }
        TextView activeCountView = host.findViewById(R.id.barbers_active_count);
        activeCountView.setText("Activos  " + activeCount + "/" + rows.size());

        LinearLayout list = host.findViewById(R.id.barbers_list);
        list.removeAllViews();
        for (BarberRow row : rows) {
            if (!matches(row)) {
                continue;
            }
            View item = LayoutInflater.from(host).inflate(
                    R.layout.item_admin_barber, list, false);
            list.addView(item);
            TextView avatar = item.findViewById(R.id.barber_avatar);
            TextView name = item.findViewById(R.id.barber_name);
            TextView specialty = item.findViewById(R.id.barber_specialty);
            TextView phone = item.findViewById(R.id.barber_phone);
            String names = row.person == null ? "" : safe(row.person.nombres);
            String lastNames = row.person == null ? "" : safe(row.person.apellidos);
            String fullName = (names + " " + lastNames).trim();
            name.setText(fullName.isEmpty() ? "Sin nombre" : fullName);
            avatar.setText(initials(names, lastNames));
            specialty.setText(row.category == null ? "Sin especialidad"
                    : safe(row.category.nombre));
            phone.setText(row.person == null || safe(row.person.numero_celular).isEmpty()
                    ? "Sin teléfono" : row.person.numero_celular);
            SwitchMaterial active = item.findViewById(R.id.barber_active_switch);
            boolean isActive = Boolean.TRUE.equals(row.barber.estado);
            active.setOnCheckedChangeListener(null);
            active.setChecked(isActive);
            if (isActive) {
                restoreActiveStyle(item);
            } else {
                host.setDisabledCard(item, R.id.barber_active_switch);
                host.applyDarkModeToView(item);
            }
            active.setOnCheckedChangeListener((button, checked) ->
                    showStatusConfirmation(row, item, active, checked));
            item.findViewById(R.id.action_edit_barber).setOnClickListener(v ->
                    openBarberForm(row));
        }
    }

    private void openBarberForm(BarberRow row) {
        if (row != null && row.barber.idbarberos < 0L) {
            String token = SessionManager.getToken(host);
            sincronizacionLocal.sincronizarBarberos(token, (ok, failed) ->
                    executor.execute(() -> {
                        Barberos local = database.barberosDAO()
                                .obtenerPorId(row.barber.idbarberos);
                        if (local == null) {
                            host.runOnUiThread(() -> {
                                loadBarbers();
                                Toast.makeText(host,
                                        "El barbero ya estaba en el servidor; se actualizó la lista.",
                                        Toast.LENGTH_LONG).show();
                            });
                        } else {
                            showBarberForm(row);
                        }
                    }));
            return;
        }
        showBarberForm(row);
    }

    private void showBarberForm(BarberRow row) {
        executor.execute(() -> {
            List<ues.edu.sv.proyect_bs.modelos.TipoDocumento> documents =
                    database.tipoDocumentoDAO().obtenerTodos();
            List<CategoriaServicio> specialties =
                    database.categoriaServicioDAO().obtenerTodos();
            boolean editing = row != null && row.barber.idbarberos > 0L;
            host.runOnUiThread(() -> host.showBarberForm(editing,
                    row == null ? null : row.barber,
                    row == null ? null : row.person,
                    documents, specialties,
                    (names, lastNames, documentId, document, email, phone, password,
                            birthDate, salary, active, specialtyId) -> {
                        executor.execute(() -> {
                            String originalEmail = editing
                                    ? row.barber.correo_electronico
                                    : "";
                            Persona localPerson = row == null || row.person == null
                                    ? new Persona() : row.person;
                            Barberos localBarber = row == null
                                    ? new Barberos() : row.barber;
                            if (editing) {
                                localPerson.idpersona = row.person.idpersona;
                                localBarber.idbarberos = row.barber.idbarberos;
                                localBarber.estado = active;
                            } else if (row == null) {
                                localPerson.idpersona = nextTemporaryPersonId();
                                localBarber.idbarberos = nextTemporaryBarberId();
                                localBarber.estado = active;
                            } else {
                                localBarber.estado = active;
                            }
                            localPerson.nombres = names;
                            localPerson.apellidos = lastNames;
                            localPerson.iddocumento = documentId;
                            localPerson.identificadordoc = document;
                            localPerson.correo_electronico = null;
                            localPerson.numero_celular = phone;
                            localPerson.fecha_nacimiento = toApiBirthDate(birthDate);
                            localBarber.idpersona = localPerson.idpersona;
                            localBarber.correo_electronico = email;
                            localBarber.especialidad = specialtyId;
                            localBarber.salario = salary;
                            if (editing) {
                                localBarber.foto_perfil = row.barber.foto_perfil;
                            }
                            database.personaDAO().insertar(localPerson);
                            database.barberosDAO().insertar(localBarber);

                            try {
                                org.json.JSONObject payload = new org.json.JSONObject()
                                        .put("barberId", localBarber.idbarberos)
                                        .put("personId", localPerson.idpersona)
                                        .put("documentId", documentId)
                                        .put("specialtyId", specialtyId)
                                        .put("names", names)
                                        .put("lastNames", lastNames)
                                        .put("document", document)
                                        .put("email", email)
                                        .put("originalEmail", originalEmail)
                                        .put("phone", phone)
                                        .put("birthDate", toApiBirthDate(birthDate))
                                        .put("salary", salary)
                                        .put("estado", active)
                                        .put("password", password);
                                OperacionesPendientes.guardarJsonReemplazando(host, "barbero",
                                        editing ? "PUT" : "POST",
                                        localBarber.idbarberos, payload.toString());
                            } catch (Exception exception) {
                                Log.e("BarberosController",
                                        "No se pudo guardar la sincronización pendiente del barbero",
                                        exception);
                                host.runOnUiThread(() -> host.createLightDialogBuilder()
                                        .setTitle("Guardado local")
                                        .setMessage("El registro quedó local, pero no se pudo "
                                                + "preparar su sincronización. Vuelve a abrirlo "
                                                + "y guarda de nuevo.")
                                        .setPositiveButton("Aceptar", null)
                                        .show());
                                return;
                            }
                            CategoriaServicio localSpecialty =
                                    database.categoriaServicioDAO().obtenerPorId(specialtyId);
                            host.runOnUiThread(() -> {
                                if (row == null) {
                                    rows.add(new BarberRow(localBarber, localPerson,
                                            localSpecialty));
                                } else {
                                    row.person.nombres = names;
                                    row.person.apellidos = lastNames;
                                    row.person.iddocumento = documentId;
                                    row.person.identificadordoc = document;
                                    row.person.correo_electronico = null;
                                    row.person.numero_celular = phone;
                                    row.person.fecha_nacimiento = toApiBirthDate(birthDate);
                                    row.barber.correo_electronico = email;
                                    row.barber.especialidad = specialtyId;
                                    row.barber.salario = salary;
                                    row.barber.estado = active;
                                    row.category = localSpecialty;
                                }
                                render();
                            });

                            String token = SessionManager.getToken(host);
                            apiClient.saveBarber(token, editing,
                                    localBarber.idbarberos, localPerson.idpersona,
                                    documentId, specialtyId, names, lastNames, document, email,
                                    originalEmail,
                                    phone, password, toApiBirthDate(birthDate),
                                    salary, active, new AuthApiClient.BarberFormCallback() {
                                        @Override
                                        public void onSuccess(long barberId, long personId) {
                                            executor.execute(() -> {
                                                if (!editing) {
                                                    Barberos temporaryBarber =
                                                            database.barberosDAO()
                                                                    .obtenerPorId(localBarber.idbarberos);
                                                    Persona temporaryPerson =
                                                            database.personaDAO()
                                                                    .obtenerPorId(localPerson.idpersona);
                                                    if (temporaryBarber != null) {
                                                        database.barberosDAO().eliminar(temporaryBarber);
                                                    }
                                                    if (temporaryPerson != null) {
                                                        database.personaDAO().eliminar(temporaryPerson);
                                                    }
                                                }
                                                Persona savedPerson = localPerson;
                                                Barberos savedBarber = localBarber;
                                                savedPerson.idpersona = personId;
                                                savedBarber.idbarberos = barberId;
                                                savedBarber.idpersona = personId;
                                                database.personaDAO().insertar(savedPerson);
                                                database.barberosDAO().insertar(savedBarber);
                                                database.operacionPendienteDAO()
                                                        .eliminarPorOperacion(
                                                                "barbero",
                                                                editing ? "PUT" : "POST",
                                                                localBarber.idbarberos);
                                                host.runOnUiThread(() -> {
                                                    render();
                                                    Toast.makeText(host,
                                                            editing
                                                                    ? "Barbero actualizado correctamente."
                                                                    : "Barbero agregado correctamente.",
                                                            Toast.LENGTH_LONG).show();
                                                });
                                            });
                                        }

                                        @Override
                                        public void onError(String message) {
                                            sincronizacionLocal.sincronizarBarberos(token,
                                                    (ok, failed) -> loadBarbers());
                                            host.runOnUiThread(() -> {
                                                if (message.startsWith("[API]")) {
                                                    host.createLightDialogBuilder()
                                                            .setTitle("Pendiente de sincronización")
                                                            .setMessage("El servidor rechazó el guardado. "
                                                                    + "El registro quedó conservado "
                                                                    + "localmente y se reintentará "
                                                                    + "al sincronizar.\n\n"
                                                                    + message.substring(5).trim())
                                                            .setPositiveButton("Aceptar", null)
                                                            .show();
                                                } else {
                                                    host.createLightDialogBuilder()
                                                            .setTitle("Guardado local")
                                                            .setMessage(message
                                                                    + "\n\nEl cambio quedó pendiente y se enviará cuando haya conexión.")
                                                            .setPositiveButton("Aceptar", null)
                                                            .show();
                                                }
                                            });
                                        }
                                    });
                        });
                    }));
        });
    }

    private void showStatusConfirmation(BarberRow row, View item, SwitchMaterial active,
                                        boolean newState) {
        active.setOnCheckedChangeListener(null);
        active.setChecked(Boolean.TRUE.equals(row.barber.estado));
        String action = newState ? "habilitar" : "deshabilitar";
        host.createLightDialogBuilder()
                .setTitle("Cambiar estado")
                .setMessage("¿Estás seguro de que quieres " + action + " a este barbero?")
                .setNegativeButton("Cancelar", (dialog, which) -> {
                    active.setOnCheckedChangeListener(null);
                    active.setChecked(Boolean.TRUE.equals(row.barber.estado));
                    active.setOnCheckedChangeListener((button, checked) ->
                            showStatusConfirmation(row, item, active, checked));
                })
                .setPositiveButton("Confirmar", (dialog, which) -> {
                    Boolean previousState = row.barber.estado;
                    row.barber.estado = newState;
                    String token = SessionManager.getToken(host);
                    executor.execute(() -> {
                        database.barberosDAO().actualizar(row.barber);
                        OperacionesPendientes.guardar(host, "barbero",
                                "PUT", row.barber.idbarberos, row.barber);
                    });
                    host.runOnUiThread(() -> {
                        active.setOnCheckedChangeListener((button, checked) ->
                                showStatusConfirmation(row, item, active, checked));
                        render();
                    });
                    apiClient.updateBarberStatus(token, row.barber,
                            new AuthApiClient.BarberStatusCallback() {
                                @Override
                                public void onSuccess() {
                                    executor.execute(() -> {
                                        database.operacionPendienteDAO()
                                                .eliminarPorOperacion(
                                                        "barbero", "PUT",
                                                        row.barber.idbarberos);
                                    });
                                    host.runOnUiThread(() -> Toast.makeText(host,
                                            "Estado del barbero actualizado correctamente.",
                                            Toast.LENGTH_LONG).show());
                                }

                                @Override
                                public void onError(String message) {
                                    host.runOnUiThread(() ->
                                            host.createLightDialogBuilder()
                                                    .setTitle("Guardado local")
                                                    .setMessage("El cambio quedó pendiente y se enviará cuando vuelva la conexión.")
                                                    .setPositiveButton("Aceptar", null)
                                                    .show());
                                }
                            });
                })
                .show();
    }

    private void restoreActiveStyle(View item) {
        TextView avatar = item.findViewById(R.id.barber_avatar);
        TextView name = item.findViewById(R.id.barber_name);
        TextView specialty = item.findViewById(R.id.barber_specialty);
        TextView phone = item.findViewById(R.id.barber_phone);
        View edit = item.findViewById(R.id.action_edit_barber);
        ((com.google.android.material.card.MaterialCardView) item)
                .setCardBackgroundColor(Color.WHITE);
        name.setTextColor(Color.rgb(37, 48, 71));
        specialty.setTextColor(Color.rgb(20, 122, 62));
        phone.setTextColor(Color.rgb(25, 122, 138));
        specialty.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(Color.rgb(20, 122, 62)));
        phone.setCompoundDrawableTintList(
                android.content.res.ColorStateList.valueOf(Color.rgb(25, 122, 138)));
        avatar.setTextColor(Color.rgb(37, 48, 71));
        avatar.setBackgroundResource(R.drawable.bg_module_profile);
        avatar.setBackgroundTintList(null);
        edit.setAlpha(1f);
        host.applyDarkModeToView(item);
    }

    private boolean matches(BarberRow row) {
        boolean active = Boolean.TRUE.equals(row.barber.estado);
        if (statusFilter == 1 && !active || statusFilter == 2 && active) {
            return false;
        }
        String text = (safe(row.person == null ? null : row.person.nombres) + " "
                + safe(row.person == null ? null : row.person.apellidos) + " "
                + safe(row.category == null ? null : row.category.nombre)).toLowerCase(Locale.ROOT);
        return searchText.isEmpty() || text.contains(searchText);
    }

    private String initials(String names, String lastNames) {
        String first = names.isEmpty() ? "" : names.substring(0, 1);
        String last = lastNames.isEmpty() ? "" : lastNames.substring(0, 1);
        return (first + last).toUpperCase(Locale.ROOT);
    }

    private long nextTemporaryPersonId() {
        long minimum = -1L;
        for (BarberRow row : rows) {
            if (row.person != null && row.person.idpersona < minimum) {
                minimum = row.person.idpersona;
            }
        }
        return minimum - 1L;
    }

    private long nextTemporaryBarberId() {
        long minimum = -1L;
        for (BarberRow row : rows) {
            if (row.barber != null && row.barber.idbarberos < minimum) {
                minimum = row.barber.idbarberos;
            }
        }
        return minimum - 1L;
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private String toApiBirthDate(String value) {
        if (value == null) {
            return "";
        }
        String[] parts = value.trim().split("/");
        if (parts.length == 3) {
            return parts[2] + "-" + parts[1] + "-" + parts[0];
        }
        return value.trim();
    }

    private static final class BarberRow {
        final Barberos barber;
        final Persona person;
        CategoriaServicio category;

        BarberRow(Barberos barber, Persona person, CategoriaServicio category) {
            this.barber = barber;
            this.person = person;
            this.category = category;
        }
    }
}
