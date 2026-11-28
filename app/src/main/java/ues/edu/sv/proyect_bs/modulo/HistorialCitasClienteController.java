package ues.edu.sv.proyect_bs;

import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.AdapterView;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.material.appbar.MaterialToolbar;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.Barberos;
import ues.edu.sv.proyect_bs.modelos.CitasCliente;
import ues.edu.sv.proyect_bs.modelos.Cliente;
import ues.edu.sv.proyect_bs.modelos.Persona;
import ues.edu.sv.proyect_bs.modelos.Servicios;

final class HistorialCitasClienteController implements AdminViewController {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("h:mm a", new Locale("es", "SV"));

    private final MainActivity host;
    private final AppDB database;
    private final SincronizacionLocal sincronizacionLocal;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<AppointmentRow> history = new ArrayList<>();
    private long clientId;
    private String clientName = "";
    private String searchText = "";
    private int selectedFilter;

    HistorialCitasClienteController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
        sincronizacionLocal = new SincronizacionLocal(host);
    }

    @Override
    public void configure() {
        clientId = host.getSelectedAppointmentClientId();
        host.findViewById(R.id.toolbar_history_appointments).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_citas_cliente));
        host.configureSpinner(R.id.history_all_dropdown, Color.DKGRAY,
                "Todas", "Finalizadas", "Canceladas", "No asistió");
        Spinner filter = host.findViewById(R.id.history_all_dropdown);
        filter.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view,
                                       int position, long id) {
                selectedFilter = position;
                render();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        EditText search = findEditText(host.findViewById(R.id.admin_search_field));
        if (search != null) {
            search.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(
                        CharSequence value, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(
                        CharSequence value, int start, int before, int count) {
                    searchText = value.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }

                @Override
                public void afterTextChanged(android.text.Editable value) {
                }
            });
        }
        loadAppointments();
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

    private void loadAppointments() {
        loadCachedAppointments();
        sincronizacionLocal.sincronizarCitas(SessionManager.getToken(host),
                (synced, failed) -> {
                    if (failed > 0) {
                        android.widget.Toast.makeText(host,
                                "No se pudieron actualizar las citas. Se muestran los datos guardados.",
                                android.widget.Toast.LENGTH_LONG).show();
                    }
                    loadCachedAppointments();
                });
    }

    private void loadCachedAppointments() {
        executor.execute(() -> {
            Cliente client = database.clienteDAO().obtenerPorId(clientId);
            Persona clientPerson = client == null || client.idpersona == null
                    ? null : database.personaDAO().obtenerPorId(client.idpersona);
            clientName = fullName(clientPerson, "Cliente #" + clientId);

            List<AppointmentRow> loaded = new ArrayList<>();
            for (CitasCliente appointment
                    : database.citasClienteDAO().obtenerPorCliente(clientId)) {
                if (!CitasClienteController.isHistoricalStatus(appointment.estado)) {
                    continue;
                }
                Servicios service = database.serviciosDAO()
                        .obtenerPorId(appointment.idservicio);
                Barberos barber = database.barberosDAO()
                        .obtenerPorId(appointment.idbarbero);
                Persona barberPerson = barber == null || barber.idpersona == null
                        ? null : database.personaDAO().obtenerPorId(barber.idpersona);
                loaded.add(new AppointmentRow(appointment,
                        service == null || isBlank(service.nombre_servicio)
                                ? "Servicio #" + appointment.idservicio
                                : service.nombre_servicio,
                        fullName(barberPerson, "Barbero #" + appointment.idbarbero)));
            }
            loaded.sort((first, second) ->
                    appointmentDateTime(second.appointment)
                            .compareTo(appointmentDateTime(first.appointment)));
            history.clear();
            history.addAll(loaded);
            host.runOnUiThread(() -> {
                MaterialToolbar toolbar = host.findViewById(R.id.toolbar_history_appointments);
                toolbar.setSubtitle("Historial de " + clientName);
                render();
            });
        });
    }

    private void render() {
        LinearLayout list = host.findViewById(R.id.history_appointments_content);
        list.removeAllViews();
        ((TextView) host.findViewById(R.id.filter_history_appointments))
                .setText("Historial  -  " + history.size());

        int shown = 0;
        for (AppointmentRow row : history) {
            if (!matchesFilter(row.appointment.estado)
                    || !matchesSearch(row)) {
                continue;
            }
            View item = LayoutInflater.from(host).inflate(
                    R.layout.item_admin_client_appointment_history, list, false);
            ((TextView) item.findViewById(R.id.history_appointment_service))
                    .setText(row.serviceName);
            ((TextView) item.findViewById(R.id.history_appointment_barber))
                    .setText(row.barberName);
            ((TextView) item.findViewById(R.id.history_appointment_datetime))
                    .setText(formatDateTime(row.appointment));
            ((TextView) item.findViewById(R.id.history_appointment_state))
                    .setText(CitasClienteController.displayStatus(row.appointment.estado));
            item.findViewById(R.id.action_view_history_appointment).setOnClickListener(v ->
                    showAppointmentDetails(row));
            item.findViewById(R.id.action_delete_history_appointment)
                    .setVisibility(View.GONE);
            list.addView(item);
            host.applyDarkModeToView(item);
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(host);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(24, 32, 24, 32);
            empty.setText(history.isEmpty()
                    ? "Este cliente todavía no tiene citas en el historial."
                    : "No se encontraron citas.");
            empty.setTextColor(Color.DKGRAY);
            list.addView(empty);
        }
    }

    private boolean matchesFilter(String status) {
        String normalized = CitasClienteController.normalizeStatus(status);
        switch (selectedFilter) {
            case 1:
                return normalized.equals("completada")
                        || normalized.equals("finalizada");
            case 2:
                return normalized.equals("cancelada");
            case 3:
                return normalized.equals("noasistio");
            default:
                return true;
        }
    }

    private boolean matchesSearch(AppointmentRow row) {
        if (searchText.isEmpty()) {
            return true;
        }
        String searchable = row.serviceName + " " + row.barberName + " "
                + CitasClienteController.displayStatus(row.appointment.estado) + " "
                + formatDateTime(row.appointment);
        return searchable.toLowerCase(Locale.ROOT).contains(searchText);
    }

    private void showAppointmentDetails(AppointmentRow row) {
        host.createLightDialogBuilder()
                .setTitle("Cita #" + row.appointment.idcitas)
                .setMessage("Servicio: " + row.serviceName
                        + "\nBarbero: " + row.barberName
                        + "\nFecha y hora: " + formatDateTime(row.appointment)
                        + "\n" + CitasClienteController.displayStatus(row.appointment.estado))
                .setPositiveButton("Cerrar", null)
                .show();
    }

    private String formatDateTime(CitasCliente appointment) {
        try {
            LocalDate date = LocalDate.parse(appointment.fecha, DATE_FORMAT);
            LocalTime time = parseAppointmentTime(appointment.hora);
            return time.format(TIME_FORMAT) + "  " + date.format(
                    DateTimeFormatter.ofPattern("dd/MM/yy", Locale.getDefault()));
        } catch (DateTimeParseException exception) {
            return safe(appointment.hora) + "  " + safe(appointment.fecha);
        }
    }

    private LocalDateTime appointmentDateTime(CitasCliente appointment) {
        try {
            return LocalDateTime.of(LocalDate.parse(appointment.fecha, DATE_FORMAT),
                    parseAppointmentTime(appointment.hora));
        } catch (DateTimeParseException exception) {
            return LocalDateTime.MIN;
        }
    }

    private LocalTime parseAppointmentTime(String value) {
        if (isBlank(value)) {
            return LocalTime.MIN;
        }
        try {
            return LocalTime.parse(value);
        } catch (DateTimeParseException ignored) {
            try {
                return LocalTime.parse(value,
                        DateTimeFormatter.ofPattern("h:mm a", Locale.US));
            } catch (DateTimeParseException ignoredAgain) {
                return LocalTime.MIN;
            }
        }
    }

    private String fullName(Persona person, String fallback) {
        if (person == null) {
            return fallback;
        }
        String name = safe(person.nombres) + " " + safe(person.apellidos);
        name = name.trim();
        return name.isEmpty() ? fallback : name;
    }

    private String safe(String value) {
        return value == null ? "" : value.trim();
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static final class AppointmentRow {
        private final CitasCliente appointment;
        private final String serviceName;
        private final String barberName;

        private AppointmentRow(
                CitasCliente appointment, String serviceName, String barberName) {
            this.appointment = appointment;
            this.serviceName = serviceName;
            this.barberName = barberName;
        }
    }
}
