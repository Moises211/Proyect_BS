package ues.edu.sv.proyect_bs;

import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.graphics.Color;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.appbar.MaterialToolbar;

import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.format.DateTimeFormatter;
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

final class CitasClienteController implements AdminViewController {
    private static final DateTimeFormatter DATE_FORMAT =
            DateTimeFormatter.ISO_LOCAL_DATE;
    private static final DateTimeFormatter TIME_FORMAT =
            DateTimeFormatter.ofPattern("h:mm a", new Locale("es", "SV"));
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("America/El_Salvador");

    private final MainActivity host;
    private final AppDB database;
    private final AuthApiClient apiClient = new AuthApiClient();
    private final SincronizacionLocal sincronizacionLocal;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private long clientId;
    private String clientName = "";
    private String searchText = "";
    private final List<AppointmentRow> activeAppointments = new ArrayList<>();

    CitasClienteController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
        sincronizacionLocal = new SincronizacionLocal(host);
    }

    @Override
    public void configure() {
        clientId = host.getSelectedAppointmentClientId();
        host.findViewById(R.id.toolbar_admin_back).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_clientes));
        host.findViewById(R.id.filter_active_appointments).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_citas_cliente));
        host.findViewById(R.id.filter_history_appointments).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_historial_citas_cliente));
        host.findViewById(R.id.action_add_client_appointment).setOnClickListener(v ->
                showCreateAppointmentDialog());

        View searchField = host.findViewById(R.id.admin_search_field);
        EditText search = findEditText(searchField);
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
                        Toast.makeText(host,
                                "No se pudieron actualizar las citas. Se muestran los datos guardados.",
                                Toast.LENGTH_LONG).show();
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
                if (!isActiveAppointment(appointment)) {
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
                    appointmentDateTime(first.appointment)
                            .compareTo(appointmentDateTime(second.appointment)));
            activeAppointments.clear();
            activeAppointments.addAll(loaded);
            host.runOnUiThread(() -> {
                MaterialToolbar toolbar = host.findViewById(R.id.toolbar_admin_back);
                toolbar.setSubtitle("Citas de " + clientName);
                render();
            });
        });
    }

    private boolean isActiveAppointment(CitasCliente appointment) {
        try {
            if (appointment.fecha == null) {
                return false;
            }
            LocalDate.parse(appointment.fecha, DATE_FORMAT);
            if (isHistoricalStatus(appointment.estado)) {
                return false;
            }
            return true;
        } catch (DateTimeParseException exception) {
            return false;
        }
    }

    private LocalDateTime appointmentDateTime(CitasCliente appointment) {
        LocalDate date = LocalDate.parse(appointment.fecha, DATE_FORMAT);
        LocalTime time = parseAppointmentTime(appointment.hora);
        return LocalDateTime.of(date, time);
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

    private void render() {
        LinearLayout list = host.findViewById(R.id.active_appointments_content);
        list.removeAllViews();
        TextView activeCount = host.findViewById(R.id.filter_active_appointments);
        activeCount.setText("Activas  -  " + activeAppointments.size());

        int shown = 0;
        for (AppointmentRow row : activeAppointments) {
            if (!searchText.isEmpty()
                    && !(row.serviceName + " " + row.barberName)
                            .toLowerCase(Locale.ROOT).contains(searchText)) {
                continue;
            }
            View item = LayoutInflater.from(host).inflate(
                    R.layout.item_admin_client_appointment_active, list, false);
            ((TextView) item.findViewById(R.id.active_appointment_service))
                    .setText(row.serviceName);
            ((TextView) item.findViewById(R.id.active_appointment_barber))
                    .setText(row.barberName);
            ((TextView) item.findViewById(R.id.active_appointment_datetime))
                    .setText(formatDateTime(row.appointment));
            ((TextView) item.findViewById(R.id.active_appointment_state))
                    .setText(displayStatus(row.appointment.estado));
            item.findViewById(R.id.action_change_appointment).setOnClickListener(v ->
                    showEditAppointmentDialog(row.appointment));
            View deleteAction = item.findViewById(R.id.action_cancel_appointment);
            boolean canDelete = isPending(row.appointment);
            deleteAction.setVisibility(canDelete ? View.VISIBLE : View.GONE);
            if (canDelete) {
                deleteAction.setOnClickListener(v -> confirmDelete(row));
            }
            list.addView(item);
            host.applyDarkModeToView(item);
            shown++;
        }
        if (shown == 0) {
            TextView empty = new TextView(host);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(24, 32, 24, 32);
            empty.setText(activeAppointments.isEmpty()
                    ? "Este cliente no tiene citas activas."
                    : "No se encontraron citas.");
            empty.setTextColor(Color.DKGRAY);
            list.addView(empty);
        }
    }

    private boolean isPending(CitasCliente appointment) {
        return "pendiente".equals(normalizeStatus(appointment.estado));
    }

    static boolean isHistoricalStatus(String status) {
        String normalized = normalizeStatus(status);
        return normalized.equals("completada") || normalized.equals("finalizada")
                || normalized.equals("cancelada")
                || normalized.equals("noasistio");
    }

    static String normalizeStatus(String status) {
        if (status == null) {
            return "";
        }
        String normalized = Normalizer.normalize(
                status.trim(), Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .replaceAll("[^A-Za-z0-9]", "")
                .toLowerCase(Locale.ROOT);
        switch (normalized) {
            case "completado":
            case "finalizado":
                return "finalizada";
            case "cancelado":
                return "cancelada";
            case "noasistido":
                return "noasistio";
            default:
                return normalized;
        }
    }

    static String displayStatus(String status) {
        switch (normalizeStatus(status)) {
            case "pendiente":
                return "Estado: Pendiente";
            case "confirmada":
                return "Estado: Confirmada";
            case "enproceso":
                return "Estado: En proceso";
            case "completada":
            case "finalizada":
                return "Estado: Finalizada";
            case "cancelada":
                return "Estado: Cancelada";
            case "noasistio":
                return "Estado: No asistió";
            default:
                return "Estado: " + (status == null ? "Desconocido" : status);
        }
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

    private void showCreateAppointmentDialog() {
        showAppointmentDialog(null);
    }

    private void showEditAppointmentDialog(CitasCliente appointment) {
        showAppointmentDialog(appointment);
    }

    private void showAppointmentDialog(CitasCliente editing) {
        executor.execute(() -> {
            List<Servicios> services = new ArrayList<>();
            for (Servicios service : database.serviciosDAO().obtenerTodos()) {
                if (!Boolean.FALSE.equals(service.estado)
                        || editing != null && service.idservicio == editing.idservicio) {
                    services.add(service);
                }
            }
            List<BarberOption> barbers = new ArrayList<>();
            for (Barberos barber : database.barberosDAO().obtenerTodos()) {
                if (Boolean.FALSE.equals(barber.estado)
                        && (editing == null || barber.idbarberos != editing.idbarbero)) {
                    continue;
                }
                Persona person = barber.idpersona == null
                        ? null : database.personaDAO().obtenerPorId(barber.idpersona);
                barbers.add(new BarberOption(barber,
                        fullName(person, "Barbero #" + barber.idbarberos)));
            }
            host.runOnUiThread(() -> {
                if (services.isEmpty() || barbers.isEmpty()) {
                    Toast.makeText(host, editing == null
                                    ? "Se necesitan servicios y barberos activos para crear una cita."
                                    : "No se pudieron cargar los datos de la cita.",
                            Toast.LENGTH_LONG).show();
                    return;
                }
                buildAppointmentDialog(services, barbers, editing);
            });
        });
    }

    private void buildAppointmentDialog(
            List<Servicios> services, List<BarberOption> barbers, CitasCliente editing) {
        android.content.Context modalContext = host.createLightModalContext();
        View modalContent = LayoutInflater.from(modalContext)
                .inflate(R.layout.modal_admin_standard, null);
        ((TextView) modalContent.findViewById(R.id.modal_admin_title)).setText(
                editing == null ? "Nueva cita" : "Editar cita");
        LinearLayout fields = modalContent.findViewById(R.id.modal_admin_fields);

        Spinner barberSpinner = new Spinner(modalContext);
        host.configureModalSpinnerAppearance(barberSpinner);
        List<String> barberLabels = new ArrayList<>();
        for (BarberOption barber : barbers) {
            barberLabels.add(barber.name);
        }
        barberSpinner.setAdapter(host.createModalSpinnerAdapter(
                modalContext, barberLabels.toArray(new String[0])));
        addModalField(fields, modalContext, "Barbero", barberSpinner);
        if (editing != null) {
            barberSpinner.setSelection(findBarberPosition(barbers, editing.idbarbero));
        }

        Spinner serviceSpinner = new Spinner(modalContext);
        host.configureModalSpinnerAppearance(serviceSpinner);
        serviceSpinner.setAdapter(host.createModalSpinnerAdapter(
                modalContext, new String[]{"Selecciona un barbero"}));
        serviceSpinner.setEnabled(false);
        addModalField(fields, modalContext, "Servicio", serviceSpinner);
        List<Servicios> filteredServices = new ArrayList<>();
        Runnable updateServiceOptions = () -> {
            int barberPosition = barberSpinner.getSelectedItemPosition();
            long preferredServiceId = -1L;
            int previousServicePosition = serviceSpinner.getSelectedItemPosition();
            if (previousServicePosition > 0
                    && previousServicePosition <= filteredServices.size()) {
                preferredServiceId = filteredServices.get(previousServicePosition - 1)
                        .idservicio;
            } else if (editing != null && barberPosition >= 0
                    && barbers.get(barberPosition).barber.idbarberos == editing.idbarbero) {
                preferredServiceId = editing.idservicio;
            }

            filteredServices.clear();
            Long specialtyId = barberPosition < 0 ? null
                    : barbers.get(barberPosition).barber.especialidad;
            if (specialtyId != null && specialtyId > 0L) {
                for (Servicios service : services) {
                    if (specialtyId.equals(service.idcategoria_servicio)) {
                        filteredServices.add(service);
                    }
                }
            }

            String[] serviceLabels = new String[filteredServices.size() + 1];
            serviceLabels[0] = specialtyId == null || specialtyId <= 0L
                    ? "El barbero no tiene especialidad"
                    : filteredServices.isEmpty()
                            ? "Sin servicios para esta especialidad"
                            : "Selecciona un servicio";
            for (int index = 0; index < filteredServices.size(); index++) {
                Servicios service = filteredServices.get(index);
                serviceLabels[index + 1] = isBlank(service.nombre_servicio)
                        ? "Servicio #" + service.idservicio : service.nombre_servicio;
            }
            serviceSpinner.setAdapter(host.createModalSpinnerAdapter(
                    modalContext, serviceLabels));
            serviceSpinner.setEnabled(!filteredServices.isEmpty());

            int selection = 0;
            for (int index = 0; index < filteredServices.size(); index++) {
                if (filteredServices.get(index).idservicio == preferredServiceId) {
                    selection = index + 1;
                    break;
                }
            }
            serviceSpinner.setSelection(selection);
        };
        updateServiceOptions.run();
        barberSpinner.setOnItemSelectedListener(
                new android.widget.AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(android.widget.AdapterView<?> parent,
                                               View view, int position, long id) {
                        updateServiceOptions.run();
                    }

                    @Override
                    public void onNothingSelected(android.widget.AdapterView<?> parent) {
                    }
                });

        LocalDate initialDate = editing == null ? defaultAppointmentDate()
                : parseAppointmentDate(editing.fecha);
        LocalTime initialTime = editing == null ? defaultAppointmentTime(initialDate)
                : parseAppointmentTime(editing.hora);
        LocalDate[] selectedDate = {initialDate};
        LocalTime[] selectedTime = {initialTime};
        TextView dateValue = createPickerValue(modalContext, selectedDate[0].toString());
        TextView timeValue = createPickerValue(modalContext, selectedTime[0].format(
                DateTimeFormatter.ofPattern("HH:mm")));
        addModalField(fields, modalContext, "Fecha", dateValue);
        addModalField(fields, modalContext, "Hora de inicio", timeValue);
        dateValue.setOnClickListener(v -> {
            LocalDate initial = selectedDate[0];
            DatePickerDialog picker = new DatePickerDialog(host, (datePicker, year,
                    month, day) -> {
                LocalDate chosenDate = LocalDate.of(year, month + 1, day);
                if (chosenDate.equals(today())
                        && !minimumBookableDateTime().toLocalDate().equals(chosenDate)) {
                    Toast.makeText(host,
                            "Ya no hay tiempo suficiente para reservar hoy. Elige otro día.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                selectedDate[0] = chosenDate;
                dateValue.setText(selectedDate[0].toString());
                if (!isAtLeastTwoHoursAhead(selectedDate[0], selectedTime[0])) {
                    selectedTime[0] = defaultAppointmentTime(selectedDate[0]);
                    timeValue.setText(selectedTime[0].format(
                            DateTimeFormatter.ofPattern("HH:mm")));
                }
            }, initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth());
            LocalDate today = today();
            LocalDate lastSelectableDate = today
                    .with(java.time.temporal.TemporalAdjusters
                            .previousOrSame(DayOfWeek.MONDAY))
                    .plusDays(13);
            picker.getDatePicker().setMinDate(today.atStartOfDay(BUSINESS_ZONE)
                    .toInstant().toEpochMilli());
            picker.getDatePicker().setMaxDate(
                    lastSelectableDate.atStartOfDay(BUSINESS_ZONE)
                            .toInstant().toEpochMilli());
            picker.show();
        });

        timeValue.setOnClickListener(v -> {
            LocalTime initial = selectedTime[0];
            new TimePickerDialog(host, (picker, hour, minute) -> {
                LocalTime chosenTime = LocalTime.of(hour, minute);
                if (!isAtLeastTwoHoursAhead(selectedDate[0], chosenTime)) {
                    Toast.makeText(host,
                            "Para citas de hoy, elige una hora al menos dos horas después "
                                    + "de la hora actual.",
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                selectedTime[0] = chosenTime;
                timeValue.setText(selectedTime[0].format(
                        DateTimeFormatter.ofPattern("HH:mm")));
            }, initial.getHour(), initial.getMinute(), true).show();
        });

        Spinner statusSpinner = null;
        if (editing != null) {
            statusSpinner = new Spinner(modalContext);
            host.configureModalSpinnerAppearance(statusSpinner);
            statusSpinner.setAdapter(host.createModalSpinnerAdapter(modalContext,
                    new String[]{"Pendiente", "Confirmada", "En proceso",
                            "Finalizada", "Cancelada", "No asistió"}));
            statusSpinner.setSelection(findStatusPosition(editing.estado));
            addModalField(fields, modalContext, "Estado", statusSpinner);
        }
        final Spinner selectedStatusSpinner = statusSpinner;
        android.widget.ScrollView scrollView = new android.widget.ScrollView(modalContext);
        scrollView.addView(modalContent);
        androidx.appcompat.app.AlertDialog dialog = host.createLightDialogBuilder()
                .setView(scrollView)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton(editing == null ? "Crear cita" : "Guardar cambios", null)
                .create();
        dialog.setOnShowListener(ignored -> {
            host.styleModalButtons(dialog);
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                    .setOnClickListener(v -> {
                        long barberId = barbers.get(
                                barberSpinner.getSelectedItemPosition()).barber.idbarberos;
                        int selectedServicePosition = serviceSpinner.getSelectedItemPosition();
                        boolean compatibleServiceSelected = selectedServicePosition > 0
                                && selectedServicePosition <= filteredServices.size();
                        long serviceId = compatibleServiceSelected
                                ? filteredServices.get(selectedServicePosition - 1).idservicio
                                : editing != null && barberId == editing.idbarbero
                                        ? editing.idservicio : 0L;
                        boolean scheduleIsChanging = editing == null
                                || scheduleChanged(editing, selectedDate[0], selectedTime[0],
                                        serviceId, barberId);
                        if (scheduleIsChanging) {
                            if (!compatibleServiceSelected) {
                                Toast.makeText(host,
                                        "Selecciona un servicio de la especialidad del barbero.",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                            LocalDate today = today();
                            LocalDate lastSelectableDate = today
                                    .with(java.time.temporal.TemporalAdjusters
                                            .previousOrSame(DayOfWeek.MONDAY))
                                    .plusDays(13);
                            if (selectedDate[0].isBefore(today)
                                    || selectedDate[0].isAfter(lastSelectableDate)) {
                                Toast.makeText(host,
                                        "Selecciona una fecha de esta semana o la siguiente.",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                            if (!isAtLeastTwoHoursAhead(selectedDate[0], selectedTime[0])) {
                                Toast.makeText(host,
                                        "Para citas de hoy, elige una hora al menos dos horas "
                                                + "después de la hora actual.",
                                        Toast.LENGTH_SHORT).show();
                                return;
                            }
                        }

                        CitasCliente appointment = new CitasCliente();
                        appointment.idcitas = editing == null ? 0L : editing.idcitas;
                        appointment.fecha = selectedDate[0].format(DATE_FORMAT);
                        appointment.hora = selectedTime[0].format(
                                DateTimeFormatter.ofPattern("HH:mm:ss"));
                        appointment.estado = editing == null ? "Pendiente"
                                : STATUS_VALUES[selectedStatusSpinner.getSelectedItemPosition()];
                        appointment.idcliente = clientId;
                        appointment.idservicio = serviceId;
                        appointment.idbarbero = barberId;
                        dialog.getButton(
                                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                                .setEnabled(false);
                        AuthApiClient.AppointmentFormCallback callback =
                                new AuthApiClient.AppointmentFormCallback() {
                                    @Override
                                    public void onSuccess(CitasCliente saved) {
                                        executor.execute(() -> {
                                            database.citasClienteDAO().insertar(saved);
                                            host.runOnUiThread(() -> {
                                                dialog.dismiss();
                                                loadCachedAppointments();
                                                Toast.makeText(host,
                                                        editing == null
                                                                ? "Cita creada para "
                                                                        + clientName + "."
                                                                : "Cita actualizada correctamente.",
                                                        Toast.LENGTH_LONG).show();
                                            });
                                        });
                                    }

                                    @Override
                                    public void onError(String message) {
                                        dialog.getButton(
                                                androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                                                .setEnabled(true);
                                        Toast.makeText(host, message,
                                                Toast.LENGTH_LONG).show();
                                    }
                                };
                        if (editing == null) {
                            apiClient.createClientAppointment(
                                    SessionManager.getToken(host), appointment, callback);
                        } else {
                            apiClient.updateClientAppointment(
                                    SessionManager.getToken(host), appointment, callback);
                        }
                    });
        });
        dialog.show();
    }

    private LocalDate parseAppointmentDate(String value) {
        try {
            return LocalDate.parse(value, DATE_FORMAT);
        } catch (DateTimeParseException exception) {
            return today();
        }
    }

    private LocalDate today() {
        return LocalDate.now(BUSINESS_ZONE);
    }

    private LocalDateTime minimumBookableDateTime() {
        return LocalDateTime.now(BUSINESS_ZONE).plusHours(2);
    }

    private LocalDate defaultAppointmentDate() {
        LocalDate today = today();
        return minimumBookableDateTime().toLocalDate().isAfter(today)
                ? today.plusDays(1) : today;
    }

    private LocalTime defaultAppointmentTime(LocalDate date) {
        if (!date.equals(today())) {
            return LocalTime.of(9, 0);
        }
        LocalDateTime minimum = minimumBookableDateTime();
        if (!minimum.toLocalDate().equals(date)) {
            return LocalTime.of(9, 0);
        }
        LocalDateTime roundedUp = minimum.withSecond(0).withNano(0);
        if (minimum.getSecond() > 0 || minimum.getNano() > 0) {
            roundedUp = roundedUp.plusMinutes(1);
        }
        return roundedUp.toLocalTime();
    }

    private boolean isAtLeastTwoHoursAhead(LocalDate date, LocalTime time) {
        return !date.equals(today())
                || !LocalDateTime.of(date, time).isBefore(minimumBookableDateTime());
    }

    private int findBarberPosition(List<BarberOption> barbers, long barberId) {
        for (int index = 0; index < barbers.size(); index++) {
            if (barbers.get(index).barber.idbarberos == barberId) {
            return index;
            }
        }
        return 0;
    }

    private int findStatusPosition(String status) {
        String normalized = normalizeStatus(status);
        for (int index = 0; index < STATUS_VALUES.length; index++) {
            if (normalizeStatus(STATUS_VALUES[index]).equals(normalized)) {
            return index;
            }
        }
        return 0;
    }

    private boolean scheduleChanged(CitasCliente existing, LocalDate date, LocalTime time,
                                long serviceId, long barberId) {
        return !java.util.Objects.equals(existing.fecha, date.format(DATE_FORMAT))
            || !parseAppointmentTime(existing.hora).equals(time)
            || existing.idservicio != serviceId
            || existing.idbarbero != barberId;
    }

    private static final String[] STATUS_VALUES = {
            "Pendiente", "Confirmada", "En_Proceso",
            "Completada", "Cancelada", "No_Asistio"
    };

    private void confirmDelete(AppointmentRow row) {
        if (!isPending(row.appointment)) {
            return;
        }
        host.createLightDialogBuilder()
            .setTitle("Eliminar cita pendiente")
            .setMessage("¿Deseas eliminar esta cita? Esta acción no se puede deshacer.")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar", (dialog, which) ->
                    apiClient.deleteClientAppointment(SessionManager.getToken(host),
                            row.appointment.idcitas,
                            new AuthApiClient.AppointmentActionCallback() {
                                @Override
                                public void onSuccess() {
                                    executor.execute(() -> {
                                        database.citasClienteDAO().eliminar(row.appointment);
                                        host.runOnUiThread(() -> {
                                            loadCachedAppointments();
                                            Toast.makeText(host, "Cita eliminada.",
                                                    Toast.LENGTH_SHORT).show();
                                        });
                                    });
                                }

                                @Override
                                public void onError(String message) {
                                    Toast.makeText(host, message,
                                            Toast.LENGTH_LONG).show();
                                }
                            }))
            .show();
    }

    private void addModalField(
            LinearLayout fields, android.content.Context context, String label, View field) {
        host.addModalFieldLabel(fields, context, label);
        fields.addView(field, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(44)));
    }

    private TextView createPickerValue(android.content.Context context, String text) {
        TextView value = new TextView(context);
        value.setGravity(Gravity.CENTER_VERTICAL);
        value.setPadding(dp(12), 0, dp(12), 0);
        value.setBackgroundResource(R.drawable.bg_admin_modal_field);
        value.setText(text);
        value.setTextColor(Color.parseColor("#263248"));
        value.setTextSize(16);
        return value;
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

    private int dp(int value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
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

    private static final class BarberOption {
        private final Barberos barber;
        private final String name;

        private BarberOption(Barberos barber, String name) {
            this.barber = barber;
            this.name = name;
        }
    }
}
