package ues.edu.sv.proyect_bs;

import android.graphics.Color;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import com.google.android.material.appbar.MaterialToolbar;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import ues.edu.sv.proyect_bs.data.AppDB;
import ues.edu.sv.proyect_bs.modelos.BeneficiosCliente;
import ues.edu.sv.proyect_bs.modelos.Beneficios;
import ues.edu.sv.proyect_bs.modelos.CategoriaServicio;
import ues.edu.sv.proyect_bs.modelos.Cliente;
import ues.edu.sv.proyect_bs.modelos.Persona;
import ues.edu.sv.proyect_bs.modelos.PuntosCliente;
import ues.edu.sv.proyect_bs.modelos.Servicios;
import ues.edu.sv.proyect_bs.modelos.TarifaPuntos;

final class BeneficiosClienteController implements AdminViewController {
    private final MainActivity host;
    private final AppDB database;
    private final AuthApiClient apiClient = new AuthApiClient();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private String searchText = "";
    private int statusFilter;
    private long clientId;

    BeneficiosClienteController(MainActivity host) {
        this.host = host;
        database = AppDB.getInstance(host);
    }

    @Override
    public void configure() {
        clientId = host.getSelectedBenefitClientId();
        host.findViewById(R.id.toolbar_benefits_client).setOnClickListener(v ->
                host.showScreen(R.layout.pantalla_beneficios));
        host.configureSpinner(R.id.dropdown_benefit_status, Color.WHITE,
                "Todos", "Disponibles", "Consumidos");
        ((Spinner) host.findViewById(R.id.dropdown_benefit_status))
                .setOnItemSelectedListener(
                        new android.widget.AdapterView.OnItemSelectedListener() {
                            @Override
                            public void onItemSelected(
                                    android.widget.AdapterView<?> parent,
                                    View view, int position, long id) {
                                statusFilter = position;
                                render();
                            }

                            @Override
                            public void onNothingSelected(
                                    android.widget.AdapterView<?> parent) {
                            }
                        });
        EditText search = findSearchInput();
        if (search != null) {
            search.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                    searchText = s.toString().trim().toLowerCase(Locale.ROOT);
                    render();
                }
                @Override public void afterTextChanged(android.text.Editable s) {}
            });
        }
        loadData();
    }

    private EditText findSearchInput() {
        View field = host.findViewById(R.id.admin_search_field);
        if (field instanceof EditText) return (EditText) field;
        if (field instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) field;
            for (int index = 0; index < group.getChildCount(); index++) {
                View child = group.getChildAt(index);
                if (child instanceof EditText) return (EditText) child;
                if (child instanceof android.view.ViewGroup) {
                    android.view.ViewGroup nested = (android.view.ViewGroup) child;
                    for (int nestedIndex = 0; nestedIndex < nested.getChildCount(); nestedIndex++) {
                        if (nested.getChildAt(nestedIndex) instanceof EditText) {
                            return (EditText) nested.getChildAt(nestedIndex);
                        }
                    }
                }
            }
        }
        return null;
    }

    private void loadData() {
        executor.execute(() -> {
            Cliente client = database.clienteDAO().obtenerPorId(clientId);
            Persona person = client == null || client.idpersona == null
                    ? null : database.personaDAO().obtenerPorId(client.idpersona);
            TarifaPuntos tariff =
                    database.tarifaPuntosDAO().obtenerPrimera();
            host.runOnUiThread(() -> {
                MaterialToolbar toolbar = host.findViewById(R.id.toolbar_benefits_client);
                String name = person == null ? "Cliente #" + clientId
                        : ((person.nombres == null ? "" : person.nombres.trim()) + " "
                        + (person.apellidos == null ? "" : person.apellidos.trim())).trim();
                toolbar.setSubtitle("Administración Beneficios " + name);
                if (tariff != null) {
                    TextView baseRate = findTextViewByDrawableHost();
                    if (baseRate != null) {
                        double amount = tariff.tarifamonetaria == null ? 1d : tariff.tarifamonetaria;
                        int pts = tariff.puntos == null ? 1 : tariff.puntos;
                        baseRate.setText("Gasto de $ " + String.format(Locale.US, "%.2f", amount)
                                + " = " + pts + " Pts.");
                    }
                }
                render();
            });
        });
    }

    private TextView findTextViewByDrawableHost() {
        View root = host.findViewById(android.R.id.content);
        return findTextByText(root, "Gasto de $");
    }

    private TextView findTextByText(View view, String prefix) {
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (text.getText() != null
                    && text.getText().toString().startsWith(prefix)) return text;
        }
        if (view instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                TextView result = findTextByText(group.getChildAt(index), prefix);
                if (result != null) return result;
            }
        }
        return null;
    }

    private void render() {
        executor.execute(() -> {
            List<Beneficios> benefits = database.beneficiosDAO().obtenerTodos();
            List<BeneficiosCliente> assignments =
                    database.beneficiosClienteDAO().obtenerPorCliente(clientId);
            List<Servicios> services = database.serviciosDAO().obtenerTodos();
            List<CategoriaServicio> categories =
                    database.categoriaServicioDAO().obtenerTodos();
            Map<Long, String> resolvedTitles = new HashMap<>();
            Map<Long, Beneficios> benefitsById = new HashMap<>();
            for (Beneficios benefit : benefits) {
                benefitsById.put(benefit.idbeneficio, benefit);
                resolvedTitles.put(benefit.idbeneficio,
                        resolveBenefitTitle(benefit, services, categories));
            }
            host.runOnUiThread(() -> {
                LinearLayout list = host.findViewById(R.id.benefits_client_list);
                list.removeAllViews();
                int displayedCount = 0;
                for (BeneficiosCliente assignment : assignments) {
                    boolean consumed = assignment.fechacanje != null
                            && !assignment.fechacanje.trim().isEmpty();
                    if (statusFilter == 1 && consumed
                            || statusFilter == 2 && !consumed) {
                        continue;
                    }
                    String title = resolvedTitles.getOrDefault(assignment.idbeneficio,
                            "Beneficio #" + assignment.idbeneficio);
                    if (!searchText.isEmpty()
                            && !title.toLowerCase(Locale.ROOT).contains(searchText)) {
                        continue;
                    }
                    Beneficios benefit = benefitsById.get(assignment.idbeneficio);
                    View item = LayoutInflater.from(host).inflate(
                            R.layout.item_admin_benefit_redeemed, list, false);
                    ((TextView) item.findViewById(R.id.benefit_redeemed_title))
                            .setText(title);
                    TextView cost = item.findViewById(R.id.benefit_redeemed_cost);
                    cost.setText(benefit == null
                            ? "Costo no disponible"
                            : "Costo     "
                                    + (benefit.costepuntos == null
                                            ? 0 : benefit.costepuntos)
                                    + " Pts");
                    TextView date = item.findViewById(R.id.benefit_redeemed_date);
                    date.setText(consumed
                            ? "Consumido: " + assignment.fechacanje
                            : "Disponible para consumo");
                    setAssignmentStatus(item, consumed);
                    item.findViewById(R.id.action_consume_assigned_benefit)
                            .setOnClickListener(v -> confirmConsumption(assignment));
                    item.findViewById(R.id.action_delete_assigned_benefit)
                            .setOnClickListener(v -> confirmRemoval(
                                    assignment, benefit));
                    list.addView(item);
                    host.applyDarkModeToView(item);
                    displayedCount++;
                }
                if (displayedCount == 0) {
                    TextView empty = new TextView(host);
                    empty.setGravity(android.view.Gravity.CENTER);
                    empty.setPadding(24, 24, 24, 24);
                    empty.setText(assignments.isEmpty()
                            ? "Este cliente aún no tiene beneficios asignados."
                            : "No se encontraron beneficios asignados.");
                    empty.setTextColor(Color.DKGRAY);
                    list.addView(empty);
                }
                ((TextView) host.findViewById(R.id.assigned_benefits_count))
                        .setText("Asignados: " + displayedCount);
            });
        });
    }

    private void setAssignmentStatus(View item, boolean consumed) {
        TextView title = item.findViewById(R.id.benefit_redeemed_title);
        TextView cost = item.findViewById(R.id.benefit_redeemed_cost);
        TextView badge = item.findViewById(R.id.benefit_client_status_badge);
        android.widget.ImageView icon =
                item.findViewById(R.id.benefit_client_status_icon);
        View consumeAction =
                item.findViewById(R.id.action_consume_assigned_benefit);
        View deleteAction =
                item.findViewById(R.id.action_delete_assigned_benefit);
        int textColor = Color.parseColor(consumed ? "#555555" : "#252525");
        title.setTextColor(textColor);
        cost.setTextColor(Color.parseColor(consumed ? "#777777" : "#009B52"));
        badge.setText(consumed ? "Consumido" : "Disponible");
        badge.setBackgroundTintList(ColorStateList.valueOf(
                Color.parseColor(consumed ? "#C51B20" : "#147A3E")));
        consumeAction.setVisibility(consumed ? View.GONE : View.VISIBLE);
        deleteAction.setVisibility(consumed ? View.GONE : View.VISIBLE);
        icon.setBackgroundResource(consumed
                ? R.drawable.bg_benefit_avatar_disabled
                : R.drawable.bg_benefit_avatar);
        icon.setImageTintList(ColorStateList.valueOf(
                Color.parseColor(consumed ? "#A5A5A5" : "#D5A916")));
    }

    private void confirmConsumption(BeneficiosCliente assignment) {
        host.createLightDialogBuilder()
                .setTitle("Confirmar consumo")
                .setMessage("¿Marcar este beneficio como consumido? "
                        + "No se descontarán puntos nuevamente.")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Canjear", (dialog, which) ->
                        apiClient.consumeBenefitClient(
                                SessionManager.getToken(host), assignment,
                                new AuthApiClient.BenefitClientFormCallback() {
                                    @Override
                                    public void onSuccess(BeneficiosCliente consumed) {
                                        executor.execute(() -> {
                                            database.beneficiosClienteDAO()
                                                    .insertar(consumed);
                                            host.runOnUiThread(() -> {
                                                render();
                                                Toast.makeText(host,
                                                        "Beneficio consumido.",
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

    private void confirmRemoval(
            BeneficiosCliente assignment, Beneficios benefit) {
        int refund = benefit == null || benefit.costepuntos == null
                ? 0 : benefit.costepuntos;
        host.createLightDialogBuilder()
                .setTitle("Eliminar beneficio")
                .setMessage("Se devolverán " + refund
                        + " puntos al cliente. ¿Deseas continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Eliminar", (dialog, which) ->
                        apiClient.deleteBenefitClient(
                                SessionManager.getToken(host),
                                assignment.idbeneficioscliente,
                                new AuthApiClient.BenefitActionCallback() {
                                    @Override
                                    public void onSuccess() {
                                        executor.execute(() -> {
                                            database.beneficiosClienteDAO()
                                                    .eliminar(assignment);
                                            PuntosCliente points =
                                                    database.puntosClienteDAO()
                                                            .obtenerPorId(clientId);
                                            if (points == null) {
                                                points = new PuntosCliente();
                                                points.idcliente = clientId;
                                            }
                                            points.cantidadpuntos =
                                                    (points.cantidadpuntos == null
                                                            ? 0 : points.cantidadpuntos)
                                                            + refund;
                                            database.puntosClienteDAO().insertar(points);
                                            host.runOnUiThread(() -> {
                                                render();
                                                Toast.makeText(host,
                                                        "Beneficio eliminado y puntos devueltos.",
                                                        Toast.LENGTH_LONG).show();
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

    private String resolveBenefitTitle(Beneficios benefit,
                                       List<Servicios> services,
                                       List<CategoriaServicio> categories) {
        if (benefit.servicio != null && benefit.servicio > 0) {
            for (Servicios service : services) {
                if (benefit.servicio != null
                        && service.idservicio == benefit.servicio
                        && service.nombre_servicio != null
                        && !service.nombre_servicio.trim().isEmpty()) {
                    return service.nombre_servicio;
                }
            }
        }
        if (benefit.categoria != null && benefit.categoria > 0) {
            for (CategoriaServicio category : categories) {
                if (category.idcategoria_servicio == benefit.categoria
                        && category.nombre != null) {
                    return category.nombre;
                }
            }
        }
        return "Beneficio #" + benefit.idbeneficio;
    }

}
